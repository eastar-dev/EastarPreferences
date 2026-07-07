package dev.eastar.pref.processor

import dev.eastar.pref.annotation.BooleanDefault
import dev.eastar.pref.annotation.Contains
import dev.eastar.pref.annotation.DataStore
import dev.eastar.pref.annotation.EnumDefault
import dev.eastar.pref.annotation.FloatDefault
import dev.eastar.pref.annotation.IntDefault
import dev.eastar.pref.annotation.Key
import dev.eastar.pref.annotation.LongDefault
import dev.eastar.pref.annotation.Remove
import dev.eastar.pref.annotation.StringDefault
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FLOAT
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.INT
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LONG
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.SET
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import java.io.OutputStreamWriter

/**
 * `@DataStore` interface로부터 DataStore(Preferences) 입출력 object를 생성한다.
 *
 * spec이 선언한 형태만 생성한다. 단, 프로퍼티(flow) 형태는 get/set 을 자동 파생한다.
 * - `val x: Flow<T>` → flow + `getX()`/`setX(value)` 자동 파생 (Boolean getter 는 `isX()`.
 *   같은 base 에 직접 선언하면 그 선언을 사용)
 * - `@Remove`/`@Contains` 마커 → `removeX()`/`containsX()` 자동 파생 (직접 선언 시 그 선언을 사용)
 * - `suspend fun getX(): T` → getter만
 * - `suspend fun setX(value: T)` → setter만
 * - `suspend fun removeX()` → remove만
 * - `suspend fun containsX(): Boolean` → contains만
 *
 * 같은 base 이름으로 수렴하는 선언들(예: `val enabled: Flow<Boolean>` + `getEnabled()` + `setEnabled()`)은
 * 하나의 entry로 병합되어 키 상수 1개를 공유한다. 함수 선언에는 비어있지 않은 `@Key`가 필수이고
 * (접두사 제거로 인한 암묵 키 금지) 프로퍼티는 생략 시 프로퍼티명이 키다.
 * 같은 base 선언들의 키 값은 일치해야 한다. 기본값 애너테이션은 base당 한 선언에만 붙인다.
 * `@DataStore(export = true)`는 `dataStore`를 public으로, `clear = true`는 `suspend fun clear()`를 생성한다.
 */
class DataStorePreferencesGenerator(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) {

    fun generate(spec: KSClassDeclaration) {
        val packageName = spec.packageName.asString()
        val simpleName = spec.simpleName.asString()
        // object명 = spec명 + "DataStore". 이미 "DataStore"로 끝나면 생성물과 충돌한다.
        if (simpleName.endsWith("DataStore")) {
            logger.error(
                "@DataStore interface 이름은 'DataStore'로 끝날 수 없습니다(생성 object명과 충돌): $simpleName",
                spec,
            )
            return
        }
        val objectName = simpleName + "DataStore"
        val annotation = spec.annotation(SHORT_DATASTORE)
        // name 생략(빈 문자열) 시 spec(interface) 이름을 DataStore 파일명으로 사용한다.
        val nameArg = annotation?.arg("name") as? String
        val storeName = nameArg?.takeIf { it.isNotEmpty() } ?: simpleName
        // export=true 면 dataStore 를 public 으로 노출한다(원자적 다중키 edit 등 직접 연산용).
        val export = annotation?.arg("export") as? Boolean ?: false
        val clear = annotation?.arg("clear") as? Boolean ?: false

        val declarations = spec.getDeclaredProperties().mapNotNull { toDeclaration(it) }.toList() +
            spec.getDeclaredFunctions().filter { it.isAbstract }.mapNotNull { toDeclaration(it) }.toList()
        if (declarations.isEmpty()) {
            logger.warn("@DataStore interface 에 property·함수가 없습니다: $objectName", spec)
        }

        val entries = declarations.groupBy { it.baseName }.mapNotNull { (base, decls) -> mergeEntry(base, decls) }
        if (entries.any { it.baseName == "dataStore" }) {
            logger.error("base 이름 'dataStore' 는 생성물 내부 멤버와 충돌하므로 사용할 수 없습니다", spec)
            return
        }
        if (clear && declarations.any { it.memberName == "clear" }) {
            logger.error("clear = true 와 'clear' 멤버 선언이 충돌합니다", spec)
            return
        }

        // dataStore는 저장 필드가 아니라 computed get → object 초기화 시 context를 건드리지 않아
        // 단위 테스트(DataStoreRuntime.overrideForTest)에서 안전하다.
        val dataStoreProperty = PropertySpec.builder("dataStore", DATA_STORE_OF_PREFERENCES)
            .apply { if (!export) addModifiers(KModifier.PRIVATE) }
            .getter(
                FunSpec.getterBuilder()
                    .addStatement("return %T.getDataStore(%S)", DATASTORE_RUNTIME, storeName)
                    .build(),
            )
            .build()

        val objectBuilder = TypeSpec.objectBuilder(objectName)
            .addSuperinterface(ClassName(packageName, simpleName))
            .addProperty(dataStoreProperty)

        entries.forEach { entry -> addEntry(objectBuilder, entry) }

        if (clear) {
            objectBuilder.addFunction(
                FunSpec.builder("clear")
                    .addModifiers(KModifier.SUSPEND)
                    .addStatement("dataStore.%M { it.clear() }", EDIT_MEMBER)
                    .build(),
            )
        }

        val fileSpec = FileSpec.builder(packageName, objectName)
            .addFileComment("Generated by prefs-processor. DO NOT EDIT.")
            .addType(objectBuilder.build())
            .build()

        val containingFile = spec.containingFile ?: return
        codeGenerator.createNewFile(
            Dependencies(aggregating = false, containingFile),
            packageName,
            objectName,
        ).use { stream ->
            OutputStreamWriter(stream, Charsets.UTF_8).use { fileSpec.writeTo(it) }
        }
    }

    /** entry 1개 → 키 상수 + 선언된 facet(flow/get/set/remove/contains)의 override 를 object에 추가한다. */
    private fun addEntry(objectBuilder: TypeSpec.Builder, entry: EntryModel) {
        val keyProperty = entry.baseName + "Key"
        // enum 은 String 키에 .name 으로 저장하고, 읽을 때 valueOf + runCatching 으로 매핑한다.
        val readExpr = when {
            entry.enumType != null && entry.defaultLiteral == null ->
                CodeBlock.of("it[%N]?.let { name -> runCatching { %T.valueOf(name) }.getOrNull() }", keyProperty, entry.enumType)
            entry.enumType != null ->
                CodeBlock.of("it[%N]?.let { name -> runCatching { %T.valueOf(name) }.getOrNull() } ?: %L", keyProperty, entry.enumType, entry.defaultLiteral)
            entry.defaultLiteral == null -> CodeBlock.of("it[%N]", keyProperty)
            else -> CodeBlock.of("it[%N] ?: %L", keyProperty, entry.defaultLiteral)
        }

        val storedKeyType = if (entry.enumType != null) STRING else entry.valueTypeName.copy(nullable = false)
        objectBuilder.addProperty(
            PropertySpec.builder(keyProperty, PREFERENCES_KEY.parameterizedBy(storedKeyType))
                .addModifiers(KModifier.PRIVATE)
                .initializer("%M(%S)", entry.keyFactory, entry.key)
                .build(),
        )

        entry.flow?.let { flow ->
            objectBuilder.addProperty(
                PropertySpec.builder(flow.memberName, FLOW.parameterizedBy(entry.valueTypeName))
                    .addModifiers(KModifier.OVERRIDE)
                    .getter(
                        FunSpec.getterBuilder()
                            .addStatement("return dataStore.data.%M { %L }", MAP_MEMBER, readExpr)
                            .build(),
                    )
                    .build(),
            )
        }

        // getter/setter: 선언이 있으면 override 로 연결한다. 선언이 없어도 프로퍼티(flow) 형태면
        // get<Base>/set<Base> 를 자동 파생한다. Boolean getter 는 is<Base> 로 파생한다.
        val capitalized = entry.baseName.replaceFirstChar { it.uppercase() }
        val getterPrefix = if (entry.valueTypeName == BOOLEAN) "is" else "get"
        when {
            entry.get != null -> objectBuilder.addFunction(
                buildGetter(entry.get.memberName, entry, keyProperty, isOverride = true, readExpr = readExpr),
            )

            entry.flow != null -> objectBuilder.addFunction(
                buildGetter("$getterPrefix$capitalized", entry, keyProperty, isOverride = false, readExpr = readExpr),
            )
        }
        when {
            entry.set != null -> objectBuilder.addFunction(
                buildSetter(entry.set.memberName, entry.set.setterParamName ?: "value", entry, keyProperty, isOverride = true),
            )

            entry.flow != null -> objectBuilder.addFunction(
                buildSetter("set$capitalized", "value", entry, keyProperty, isOverride = false),
            )
        }

        // contains/remove: 선언이 있으면 override 로 연결하고, 없어도 @Contains/@Remove 마커면 자동 파생한다.
        when {
            entry.contains != null -> objectBuilder.addFunction(
                buildContains(entry.contains.memberName, keyProperty, isOverride = true),
            )

            entry.containsMarker -> objectBuilder.addFunction(
                buildContains("contains$capitalized", keyProperty, isOverride = false),
            )
        }
        when {
            entry.remove != null -> objectBuilder.addFunction(
                buildRemove(entry.remove.memberName, keyProperty, isOverride = true),
            )

            entry.removeMarker -> objectBuilder.addFunction(
                buildRemove("remove$capitalized", keyProperty, isOverride = false),
            )
        }
    }

    private fun buildContains(name: String, keyProperty: String, isOverride: Boolean): FunSpec =
        FunSpec.builder(name)
            .addModifiers(KModifier.SUSPEND)
            .apply { if (isOverride) addModifiers(KModifier.OVERRIDE) }
            .returns(BOOLEAN)
            .addStatement("return dataStore.data.%M().contains(%N)", FIRST_MEMBER, keyProperty)
            .build()

    private fun buildRemove(name: String, keyProperty: String, isOverride: Boolean): FunSpec =
        FunSpec.builder(name)
            .addModifiers(KModifier.SUSPEND)
            .apply { if (isOverride) addModifiers(KModifier.OVERRIDE) }
            .addStatement("dataStore.%M { it.remove(%N) }", EDIT_MEMBER, keyProperty)
            .build()

    /** getter 생성. flow 가 함께 있으면 flow.first() 로 재사용하고, 없으면 data.first() 에 readExpr 적용. */
    private fun buildGetter(
        name: String,
        entry: EntryModel,
        keyProperty: String,
        isOverride: Boolean,
        readExpr: CodeBlock,
    ): FunSpec {
        val body = if (entry.flow != null) {
            CodeBlock.of("return %N.%M()", entry.flow.memberName, FIRST_MEMBER)
        } else {
            CodeBlock.of("return dataStore.data.%M().let { %L }", FIRST_MEMBER, readExpr)
        }
        return FunSpec.builder(name)
            .addModifiers(KModifier.SUSPEND)
            .apply { if (isOverride) addModifiers(KModifier.OVERRIDE) }
            .returns(entry.valueTypeName)
            .addStatement("%L", body)
            .build()
    }

    /** setter 본문 생성. nullable 값의 null 은 키 삭제로 처리한다(DataStore 는 null 저장 불가). enum 은 .name 으로 저장. */
    private fun buildSetter(
        name: String,
        param: String,
        entry: EntryModel,
        keyProperty: String,
        isOverride: Boolean,
    ): FunSpec = FunSpec.builder(name)
        .addModifiers(KModifier.SUSPEND)
        .apply { if (isOverride) addModifiers(KModifier.OVERRIDE) }
        .addParameter(param, entry.valueTypeName)
        .apply {
            val stored = if (entry.enumType != null) "$param.name" else param
            if (entry.valueTypeName.isNullable) {
                val storedNullable = if (entry.enumType != null) "$param?.name" else param
                addStatement(
                    "dataStore.%M { if (%N == null) it.remove(%N) else it[%N] = %L }",
                    EDIT_MEMBER, param, keyProperty, keyProperty, storedNullable,
                )
            } else {
                addStatement("dataStore.%M { it[%N] = %L }", EDIT_MEMBER, keyProperty, stored)
            }
        }
        .build()

    /** `val x: Flow<T>` → FLOW 선언. var·비Flow 프로퍼티는 에러. */
    private fun toDeclaration(prop: KSPropertyDeclaration): Declaration? {
        val name = prop.simpleName.asString()
        if (prop.isMutable) {
            logger.error(
                "@DataStore 의 property 는 val Flow<T> 만 지원합니다 " +
                    "(var 불가 — get/set 은 suspend fun getX()/setX(value) 로 선언): $name",
                prop,
            )
            return null
        }
        val type = prop.type.resolve()
        if (type.declaration.qualifiedName?.asString() != "kotlinx.coroutines.flow.Flow") {
            logger.error("@DataStore 의 property 는 Flow<T> 타입이어야 합니다: $name", prop)
            return null
        }
        val valueType = type.arguments.firstOrNull()?.type?.resolve() ?: run {
            logger.error("Flow 타입 인자를 확인할 수 없습니다: $name", prop)
            return null
        }
        return Declaration(Facet.FLOW, baseName = name, memberName = name, setterParamName = null, valueType, prop)
    }

    /**
     * 함수 선언 → facet 판별. get/set/remove/contains 접두사 제거 후 decapitalize 가 base.
     * - `suspend fun removeX()` (파라미터 0 + Unit) → REMOVE
     * - `suspend fun containsX(): Boolean` (파라미터 0 + Boolean) → CONTAINS
     * - `suspend fun getX(): T`·`suspend fun x(): T` (파라미터 0 + 반환) → GET
     * - `suspend fun setX(value: T)` (파라미터 1 + Unit) → SET
     */
    private fun toDeclaration(func: KSFunctionDeclaration): Declaration? {
        val name = func.simpleName.asString()
        if (Modifier.SUSPEND !in func.modifiers) {
            logger.error("@DataStore 의 함수는 suspend fun 이어야 합니다: $name", func)
            return null
        }
        if (!hasExplicitKey(func, name)) return null
        val returnType = func.returnType?.resolve() ?: run {
            logger.error("반환 타입을 확인할 수 없습니다: $name", func)
            return null
        }
        val returnsUnit = returnType.declaration.qualifiedName?.asString() == "kotlin.Unit"
        val returnsBoolean = returnType.declaration.qualifiedName?.asString() == "kotlin.Boolean"

        return when {
            func.parameters.isEmpty() && returnsUnit && name.hasPrefix("remove") -> Declaration(
                facet = Facet.REMOVE,
                baseName = name.stripPrefixOrSelf("remove"),
                memberName = name,
                setterParamName = null,
                valueType = null,
                node = func,
            )

            func.parameters.isEmpty() && returnsBoolean && name.hasPrefix("contains") -> Declaration(
                facet = Facet.CONTAINS,
                baseName = name.stripPrefixOrSelf("contains"),
                memberName = name,
                setterParamName = null,
                valueType = null,
                node = func,
            )

            func.parameters.isEmpty() && !returnsUnit -> Declaration(
                facet = Facet.GET,
                // getEnabled()·isEnabled() 모두 base "enabled" 로 수렴한다.
                baseName = name.stripPrefixOrSelf("get").takeIf { it != name } ?: name.stripPrefixOrSelf("is"),
                memberName = name,
                setterParamName = null,
                valueType = returnType,
                node = func,
            )

            func.parameters.size == 1 && returnsUnit -> Declaration(
                facet = Facet.SET,
                baseName = name.stripPrefixOrSelf("set"),
                memberName = name,
                setterParamName = func.parameters.first().name?.asString(),
                valueType = func.parameters.first().type.resolve(),
                node = func,
            )

            else -> {
                logger.error(
                    "@DataStore 의 함수는 getter(suspend fun getX(): T) / setter(suspend fun setX(value: T)) / " +
                        "remove(suspend fun removeX()) / contains(suspend fun containsX(): Boolean) " +
                        "형태만 지원합니다(동적 키 미지원): $name",
                    func,
                )
                null
            }
        }
    }

    /**
     * 함수는 접두사(get/set/remove/contains) 제거로 키가 암묵 유도되는 것을 막기 위해
     * 비어있지 않은 @Key(key) 를 필수로 요구한다. (프로퍼티는 이름 자체가 키라 생략 가능)
     */
    private fun hasExplicitKey(node: KSAnnotated, name: String): Boolean {
        val key = node.annotation(SHORT_KEY)?.arg("key") as? String
        if (key.isNullOrEmpty()) {
            logger.error("@DataStore 의 함수 선언에는 @Key(\"...\") 로 디스크 키를 명시해야 합니다: $name", node)
            return false
        }
        return true
    }

    private fun String.hasPrefix(prefix: String): Boolean =
        startsWith(prefix) && length > prefix.length && this[prefix.length].isUpperCase()

    /** getRestriction() → "restriction". 접두사가 없으면 함수명 그대로. */
    private fun String.stripPrefixOrSelf(prefix: String): String = this
        .takeIf { it.hasPrefix(prefix) }
        ?.removePrefix(prefix)
        ?.replaceFirstChar { it.lowercase() }
        ?: this

    /** 같은 base 선언들을 entry 1개로 병합한다. facet 중복·타입 불일치·애너테이션 중복은 에러. */
    private fun mergeEntry(baseName: String, decls: List<Declaration>): EntryModel? {
        val representative = decls.first().node
        decls.groupBy { it.facet }.filterValues { it.size > 1 }.keys.forEach { facet ->
            logger.error("base '$baseName' 에 $facet 선언이 중복됩니다", representative)
            return null
        }
        // remove/contains 는 값 타입 정보가 없으므로 flow/get/set 중 하나가 반드시 함께 선언돼야 한다.
        val typedDecls = decls.filter { it.valueType != null }
        if (typedDecls.isEmpty()) {
            logger.error(
                "base '$baseName' 은 remove/contains 만 선언돼 키 타입을 알 수 없습니다 — flow/get/set 중 하나를 함께 선언하세요",
                representative,
            )
            return null
        }
        val signatures = typedDecls.mapNotNull { it.valueType?.signature() }.distinct()
        if (signatures.size > 1) {
            logger.error("base '$baseName' 선언들의 값 타입이 일치하지 않습니다: $signatures", representative)
            return null
        }

        val defaultNodes = decls.mapNotNull { d ->
            d.node.takeIf { node -> DEFAULT_ANNOTATIONS.any { node.annotation(it) != null } }
        }
        if (defaultNodes.size > 1) {
            logger.error("base '$baseName' 의 기본값 애너테이션은 한 선언에만 붙일 수 있습니다", representative)
            return null
        }

        // 모든 선언이 @Key 를 가진다(toDeclaration 에서 강제). 같은 base 의 최종 키 값은 일치해야 한다.
        val keyAnnotations = decls.mapNotNull { d -> d.node.annotation(SHORT_KEY)?.let { d.node to it } }
        // DataStore 는 동적 키(런타임 파라미터)가 없어 prefix/postfix 가 순수 컴파일 타임 조합뿐이라
        // @Key(key="...") 로 합친 것과 결과가 동일하다. (prefix/postfix 는 SharedPreferences 동적 키 함수 전용 개념)
        // 동작은 그대로 두되, 혼란을 줄이도록 key 로 합쳐 쓰라고 안내만 한다.
        val prefixedNode = keyAnnotations.firstOrNull { (_, annotation) ->
            !(annotation.arg("prefix") as? String).isNullOrEmpty() ||
                !(annotation.arg("postfix") as? String).isNullOrEmpty()
        }?.first
        if (prefixedNode != null) {
            logger.warn(
                "DataStore prefs 의 prefix/postfix 는 @Key(key=\"...\") 로 합친 것과 동일합니다. key 로 합쳐 쓰세요: $baseName",
                prefixedNode,
            )
        }
        val effectiveKeys = keyAnnotations.map { (_, annotation) ->
            val prefix = (annotation.arg("prefix") as? String).orEmpty()
            val postfix = (annotation.arg("postfix") as? String).orEmpty()
            val baseKey = (annotation.arg("key") as? String).takeUnless { it.isNullOrEmpty() } ?: baseName
            prefix + baseKey + postfix
        }.distinct()
        if (effectiveKeys.size > 1) {
            logger.error("base '$baseName' 선언들의 @Key 값이 서로 다릅니다: $effectiveKeys", representative)
            return null
        }
        val key = effectiveKeys.firstOrNull() ?: baseName

        val valueType = typedDecls.first().valueType ?: return null
        val defaultNode = defaultNodes.firstOrNull()
        val nullable = valueType.isMarkedNullable

        val enumDecl = valueType.declaration as? KSClassDeclaration
        if (enumDecl != null && enumDecl.classKind == ClassKind.ENUM_CLASS) {
            val enumType = ClassName(enumDecl.packageName.asString(), enumDecl.simpleName.asString())
            val defaultLiteral = if (nullable) {
                if (defaultNode?.annotation(SHORT_ENUM_DEFAULT) != null) {
                    logger.warn("nullable enum 의 @EnumDefault 는 무시되고 null 이 사용됩니다: $baseName", defaultNode)
                }
                null
            } else {
                val const = (defaultNode?.annotation(SHORT_ENUM_DEFAULT)?.arg("value") as? String)
                    ?: enumDecl.declarations.filterIsInstance<KSClassDeclaration>()
                        .firstOrNull { it.classKind == ClassKind.ENUM_ENTRY }?.simpleName?.asString()
                if (const == null) {
                    logger.error("enum 에 상수가 없습니다: $baseName", representative)
                    return null
                }
                CodeBlock.of("%T.%L", enumType, const)
            }
            return EntryModel(
                baseName = baseName,
                key = key,
                valueTypeName = if (nullable) enumType.copy(nullable = true) else enumType,
                keyFactory = STRING_KEY,
                defaultLiteral = defaultLiteral,
                flow = decls.firstOrNull { it.facet == Facet.FLOW },
                get = decls.firstOrNull { it.facet == Facet.GET },
                set = decls.firstOrNull { it.facet == Facet.SET },
                contains = decls.firstOrNull { it.facet == Facet.CONTAINS },
                remove = decls.firstOrNull { it.facet == Facet.REMOVE },
                containsMarker = decls.any { it.node.annotation(SHORT_CONTAINS) != null },
                removeMarker = decls.any { it.node.annotation(SHORT_REMOVE) != null },
                enumType = enumType,
            )
        }

        val qn = valueType.declaration.qualifiedName?.asString()
        if (nullable && qn != "kotlin.String" && qn != "kotlin.collections.Set") {
            logger.error("nullable 타입은 String? / Set<String>? 만 지원합니다: $baseName", representative)
            return null
        }

        val (valueTypeName, keyFactory, defaultLiteral) = when (qn) {
            "kotlin.Boolean" -> {
                val value = defaultNode?.annotation(SHORT_BOOLEAN_DEFAULT)?.arg("value") as? Boolean ?: false
                Triple(BOOLEAN as TypeName, BOOLEAN_KEY, CodeBlock.of("%L", value))
            }

            "kotlin.Int" -> {
                val value = (defaultNode?.annotation(SHORT_INT_DEFAULT)?.arg("value") as? Number)?.toInt() ?: 0
                Triple(INT as TypeName, INT_KEY, CodeBlock.of("%L", value))
            }

            "kotlin.Long" -> {
                val value = (defaultNode?.annotation(SHORT_LONG_DEFAULT)?.arg("value") as? Number)?.toLong() ?: 0L
                Triple(LONG as TypeName, LONG_KEY, CodeBlock.of("%L", "${value}L"))
            }

            "kotlin.Float" -> {
                val value = (defaultNode?.annotation(SHORT_FLOAT_DEFAULT)?.arg("value") as? Number)?.toFloat() ?: 0f
                Triple(FLOAT as TypeName, FLOAT_KEY, CodeBlock.of("%L", "${value}f"))
            }

            "kotlin.collections.Set" -> {
                val arg = valueType.arguments.firstOrNull()?.type?.resolve()
                if (arg?.declaration?.qualifiedName?.asString() != "kotlin.String") {
                    logger.error("Set 는 Set<String> 만 지원합니다: $baseName", representative)
                    return null
                }
                val setType = SET.parameterizedBy(STRING)
                if (nullable) {
                    Triple(setType.copy(nullable = true), STRING_SET_KEY, null)
                } else {
                    Triple(setType as TypeName, STRING_SET_KEY, CodeBlock.of("%M()", EMPTY_SET))
                }
            }

            "kotlin.String" -> if (nullable) {
                // Flow<String?> → 기본값 null. (@StringDefault 를 줘도 nullable 이므로 무시)
                if (defaultNode?.annotation(SHORT_STRING_DEFAULT) != null) {
                    logger.warn("nullable String 의 @StringDefault 는 무시되고 null 이 사용됩니다: $baseName", defaultNode)
                }
                Triple(STRING.copy(nullable = true), STRING_KEY, null)
            } else {
                val value = defaultNode?.annotation(SHORT_STRING_DEFAULT)?.arg("value") as? String ?: ""
                Triple(STRING as TypeName, STRING_KEY, CodeBlock.of("%S", value))
            }

            else -> {
                logger.error(
                    "지원하지 않는 DataStore prefs 타입: ${valueType.declaration.qualifiedName?.asString()} ($baseName)",
                    representative,
                )
                return null
            }
        }

        return EntryModel(
            baseName = baseName,
            key = key,
            valueTypeName = valueTypeName,
            keyFactory = keyFactory,
            defaultLiteral = defaultLiteral,
            flow = decls.firstOrNull { it.facet == Facet.FLOW },
            get = decls.firstOrNull { it.facet == Facet.GET },
            set = decls.firstOrNull { it.facet == Facet.SET },
            contains = decls.firstOrNull { it.facet == Facet.CONTAINS },
            remove = decls.firstOrNull { it.facet == Facet.REMOVE },
            containsMarker = decls.any { it.node.annotation(SHORT_CONTAINS) != null },
            removeMarker = decls.any { it.node.annotation(SHORT_REMOVE) != null },
        )
    }

    private fun KSType.signature(): String =
        declaration.qualifiedName?.asString().orEmpty() + if (isMarkedNullable) "?" else ""

    private data class Declaration(
        val facet: Facet,
        val baseName: String,
        val memberName: String,
        val setterParamName: String?,
        val valueType: KSType?,
        val node: KSAnnotated,
    )

    private data class EntryModel(
        val baseName: String,
        val key: String,
        val valueTypeName: TypeName,
        val keyFactory: MemberName,
        val defaultLiteral: CodeBlock?,
        val flow: Declaration?,
        val get: Declaration?,
        val set: Declaration?,
        val contains: Declaration?,
        val remove: Declaration?,
        val containsMarker: Boolean,
        val removeMarker: Boolean,
        val enumType: ClassName? = null,
    )

    private enum class Facet { FLOW, GET, SET, REMOVE, CONTAINS }

    companion object {
        private val SHORT_DATASTORE = DataStore::class.simpleName!!
        private val SHORT_KEY = Key::class.simpleName!!
        private val SHORT_CONTAINS = Contains::class.simpleName!!
        private val SHORT_REMOVE = Remove::class.simpleName!!
        private val SHORT_INT_DEFAULT = IntDefault::class.simpleName!!
        private val SHORT_STRING_DEFAULT = StringDefault::class.simpleName!!
        private val SHORT_LONG_DEFAULT = LongDefault::class.simpleName!!
        private val SHORT_BOOLEAN_DEFAULT = BooleanDefault::class.simpleName!!
        private val SHORT_FLOAT_DEFAULT = FloatDefault::class.simpleName!!
        private val SHORT_ENUM_DEFAULT = EnumDefault::class.simpleName!!
        private val DEFAULT_ANNOTATIONS =
            listOf(SHORT_INT_DEFAULT, SHORT_STRING_DEFAULT, SHORT_LONG_DEFAULT, SHORT_BOOLEAN_DEFAULT, SHORT_FLOAT_DEFAULT, SHORT_ENUM_DEFAULT)

        private val FLOAT_KEY = MemberName("androidx.datastore.preferences.core", "floatPreferencesKey")

        private val DATASTORE_RUNTIME = ClassName("dev.eastar.pref.runtime", "DataStoreRuntime")
        private val PREFERENCES = ClassName("androidx.datastore.preferences.core", "Preferences")
        private val PREFERENCES_KEY = PREFERENCES.nestedClass("Key")
        private val DATA_STORE_OF_PREFERENCES =
            ClassName("androidx.datastore.core", "DataStore").parameterizedBy(PREFERENCES)
        private val FLOW = ClassName("kotlinx.coroutines.flow", "Flow")
        private val MAP_MEMBER = MemberName("kotlinx.coroutines.flow", "map")
        private val FIRST_MEMBER = MemberName("kotlinx.coroutines.flow", "first")
        private val EDIT_MEMBER = MemberName("androidx.datastore.preferences.core", "edit")
        private val BOOLEAN_KEY = MemberName("androidx.datastore.preferences.core", "booleanPreferencesKey")
        private val INT_KEY = MemberName("androidx.datastore.preferences.core", "intPreferencesKey")
        private val LONG_KEY = MemberName("androidx.datastore.preferences.core", "longPreferencesKey")
        private val STRING_KEY = MemberName("androidx.datastore.preferences.core", "stringPreferencesKey")
        private val STRING_SET_KEY = MemberName("androidx.datastore.preferences.core", "stringSetPreferencesKey")
        private val EMPTY_SET = MemberName("kotlin.collections", "emptySet")
    }
}
