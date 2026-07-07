package dev.eastar.pref.processor

import dev.eastar.pref.annotation.BooleanDefault
import dev.eastar.pref.annotation.Contains
import dev.eastar.pref.annotation.EnumDefault
import dev.eastar.pref.annotation.Flow
import dev.eastar.pref.annotation.FloatDefault
import dev.eastar.pref.annotation.IntDefault
import dev.eastar.pref.annotation.Key
import dev.eastar.pref.annotation.LongDefault
import dev.eastar.pref.annotation.Preferences
import dev.eastar.pref.annotation.Remove
import dev.eastar.pref.annotation.StringDefault
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getDeclaredProperties
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.BOOLEAN
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FLOAT
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.INT
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LONG
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.SET
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.UNIT
import java.io.OutputStreamWriter

/**
 * `@Preferences` interface로부터 SharedPreferences 입출력 object를 생성한다.
 *
 * 생성물은 base 클래스를 상속하지 않고, 자체적으로 [android.content.SharedPreferences]를 잡아
 * getBoolean/putString 등으로 직접 입출력한다.
 */
class SharedPreferencesGenerator(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) {

    fun generate(spec: KSClassDeclaration) {
        val packageName = spec.packageName.asString()
        val simpleName = spec.simpleName.asString()
        // object명 = spec명. "Preferences"로 끝나지 않으면 "Preferences"를 붙인다.
        val objectName = if (simpleName.endsWith("Preferences")) simpleName else simpleName + "Preferences"
        // spec 이름이 "Preferences"로 끝나면 생성 object명과 같아져 같은 패키지에서 충돌한다.
        if (objectName == simpleName) {
            logger.error(
                "@Preferences interface 이름은 'Preferences'로 끝날 수 없습니다(생성 object명과 충돌): $simpleName",
                spec,
            )
            return
        }
        // name 생략(빈 문자열) 시 spec(interface) 이름을 SharedPreferences 파일명으로 사용한다.
        val nameArg = spec.annotation(SHORT_PREFERENCES)?.arg("name") as? String
        val prefsName = nameArg?.takeIf { it.isNotEmpty() } ?: simpleName
        // export=true 면 prefs 를 public 으로 노출한다(외부에서 리스너 등록 등 직접 옵저빙용).
        val exportPrefs = spec.annotation(SHORT_PREFERENCES)?.arg("export") as? Boolean ?: false
        // clear=true 면 전체 키를 삭제하는 clear() 를 생성한다(로그아웃 등 store 초기화용).
        val clear = spec.annotation(SHORT_PREFERENCES)?.arg("clear") as? Boolean ?: false
        // change=true 면 값 변경 콜백 람다 변수 onChangeListener 를 생성한다.
        val change = spec.annotation(SHORT_PREFERENCES)?.arg("change") as? Boolean ?: false

        val properties = spec.getDeclaredProperties().toList()
        // 동적 키 함수(getXxx(key)/setXxx(key,v)/removeXxx(key)/contains(key))만 있는 함수형 spec도 허용한다.
        val abstractFunctions = spec.getDeclaredFunctions().filter { it.isAbstract }.toList()
        if (properties.isEmpty() && abstractFunctions.isEmpty()) {
            logger.warn("@Preferences interface 에 property·함수가 없습니다: $objectName", spec)
        }
        if (change) {
            val memberNames = properties.map { it.simpleName.asString() } +
                abstractFunctions.map { it.simpleName.asString() }
            if (memberNames.any { it == "onChange" || it == "onChangeListener" || it == "changeListener" }) {
                logger.error("change = true 와 'onChange'/'onChangeListener'/'changeListener' 멤버 선언이 충돌합니다", spec)
                return
            }
        }

        val models = properties.mapNotNull { toModel(it) }

        // prefs는 저장 필드가 아니라 computed get → object 초기화 시 context를 건드리지 않아
        // 단위 테스트(PrefsRuntime.overrideForTest)에서 안전하다.
        val prefsProperty = PropertySpec.builder("prefs", SHARED_PREFERENCES)
            .apply { if (!exportPrefs) addModifiers(KModifier.PRIVATE) }
            .getter(
                FunSpec.getterBuilder()
                    .addStatement("return %T.getSharedPreferences(%S)", PREFS_RUNTIME, prefsName)
                    .build(),
            )
            .build()

        val objectBuilder = TypeSpec.objectBuilder(objectName)
            .addSuperinterface(ClassName(packageName, simpleName))
            .addProperty(prefsProperty)

        if (change) {
            // 리스너 강한 참조를 싱글턴 object 가 유지한다 (SharedPreferences 는 리스너를 weak 으로 보관).
            objectBuilder.addProperty(
                PropertySpec.builder("onChangeListener", ON_CHANGE_LAMBDA)
                    .addModifiers(KModifier.PRIVATE)
                    .mutable(true)
                    .initializer("null")
                    .build(),
            )
            objectBuilder.addProperty(
                PropertySpec.builder("changeListener", CHANGE_LISTENER)
                    .addModifiers(KModifier.PRIVATE)
                    .initializer(
                        "%T { sharedPreferences, key -> onChangeListener?.invoke(sharedPreferences, key) }",
                        CHANGE_LISTENER,
                    )
                    .build(),
            )
            objectBuilder.addFunction(
                FunSpec.builder("onChange")
                    .addKdoc("값 변경 콜백을 등록한다. null 을 넘기면 해제한다.")
                    .addParameter("listener", ON_CHANGE_LAMBDA)
                    .addStatement("onChangeListener = listener")
                    .beginControlFlow("if (listener != null)")
                    .addStatement("prefs.registerOnSharedPreferenceChangeListener(changeListener)")
                    .nextControlFlow("else")
                    .addStatement("prefs.unregisterOnSharedPreferenceChangeListener(changeListener)")
                    .endControlFlow()
                    .build(),
            )
        }

        models.forEach { model ->
            objectBuilder.addProperty(buildProperty(model))
            if (model.flow) {
                // 현재값 방출 후 키 변경마다 방출하는 관찰 flow. 값 읽기는 생성 프로퍼티 getter 를
                // 재사용하므로 타입·기본값이 spec 과 항상 일치한다.
                objectBuilder.addProperty(
                    PropertySpec.builder(model.name + "Flow", KOTLIN_FLOW.parameterizedBy(model.typeName))
                        .addKdoc(
                            "collect 시작 시 현재값을 먼저 방출하고, 이후 키 변경마다 방출한다.\n" +
                                "(같은 값 재저장은 리스너가 호출되지 않아 emit 되지 않는다. 변경만 원하면 `drop(1)`)",
                        )
                        .getter(
                            FunSpec.getterBuilder()
                                .beginControlFlow("return %M", CALLBACK_FLOW)
                                .addStatement(
                                    "val listener = %T.OnSharedPreferenceChangeListener { _, key -> if (key == %S) trySend(%N) }",
                                    SHARED_PREFERENCES, model.key, model.name,
                                )
                                .addStatement("prefs.registerOnSharedPreferenceChangeListener(listener)")
                                .addStatement("trySend(%N)", model.name)
                                .addStatement("%M { prefs.unregisterOnSharedPreferenceChangeListener(listener) }", AWAIT_CLOSE)
                                .endControlFlow()
                                .build(),
                        )
                        .build(),
                )
            }
            val capitalized = model.name.replaceFirstChar { it.uppercase() }
            if (model.contains) {
                objectBuilder.addFunction(
                    FunSpec.builder("contains$capitalized")
                        .returns(BOOLEAN)
                        .addStatement("return prefs.contains(%S)", model.key)
                        .build(),
                )
            }
            if (model.remove) {
                objectBuilder.addFunction(
                    FunSpec.builder("remove$capitalized")
                        .addStatement("prefs.%M { remove(%S) }", EDIT_MEMBER, model.key)
                        .build(),
                )
            }
        }

        // 동적 키 함수(getXxx(key)/setXxx(key,v)/removeXxx(key)/contains(key)) → 구현 생성. (spec의 추상 함수)
        abstractFunctions.forEach { func -> buildFunction(func)?.let { objectBuilder.addFunction(it) } }

        if (clear) {
            objectBuilder.addFunction(
                FunSpec.builder("clear")
                    .addStatement("prefs.%M { clear() }", EDIT_MEMBER)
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

    private fun buildProperty(model: PropertyModel): PropertySpec {
        val keyRef = CodeBlock.of("%S", model.key)
        val getterBody: CodeBlock
        val setterBody: CodeBlock
        when (model.kind) {
            Kind.BOOLEAN -> {
                getterBody = CodeBlock.of("return prefs.getBoolean(%L, %L)", keyRef, model.defaultLiteral)
                setterBody = CodeBlock.of("prefs.%M { putBoolean(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.INT -> {
                getterBody = CodeBlock.of("return prefs.getInt(%L, %L)", keyRef, model.defaultLiteral)
                setterBody = CodeBlock.of("prefs.%M { putInt(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.LONG -> {
                getterBody = CodeBlock.of("return prefs.getLong(%L, %L)", keyRef, model.defaultLiteral)
                setterBody = CodeBlock.of("prefs.%M { putLong(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.FLOAT -> {
                getterBody = CodeBlock.of("return prefs.getFloat(%L, %L)", keyRef, model.defaultLiteral)
                setterBody = CodeBlock.of("prefs.%M { putFloat(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.STRING_NONNULL -> {
                getterBody = CodeBlock.of("return prefs.getString(%L, %L) ?: %L", keyRef, model.defaultLiteral, model.defaultLiteral)
                setterBody = CodeBlock.of("prefs.%M { putString(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.STRING_NULLABLE -> {
                getterBody = CodeBlock.of("return prefs.getString(%L, null)", keyRef)
                setterBody = CodeBlock.of("prefs.%M { putString(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.STRING_SET -> {
                getterBody = CodeBlock.of("return prefs.getStringSet(%L, emptySet()) ?: emptySet()", keyRef)
                setterBody = CodeBlock.of("prefs.%M { putStringSet(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.STRING_SET_NULLABLE -> {
                getterBody = CodeBlock.of("return prefs.getStringSet(%L, null)", keyRef)
                setterBody = CodeBlock.of("prefs.%M { putStringSet(%L, value) }", EDIT_MEMBER, keyRef)
            }
            Kind.ENUM_NONNULL -> {
                getterBody = CodeBlock.of(
                    "return prefs.getString(%L, null)?.let { runCatching { %T.valueOf(it) }.getOrDefault(%L) } ?: %L",
                    keyRef, model.enumType, model.defaultLiteral, model.defaultLiteral,
                )
                setterBody = CodeBlock.of("prefs.%M { putString(%L, value.name) }", EDIT_MEMBER, keyRef)
            }
            Kind.ENUM_NULLABLE -> {
                getterBody = CodeBlock.of(
                    "return prefs.getString(%L, null)?.let { runCatching { %T.valueOf(it) }.getOrNull() }",
                    keyRef, model.enumType,
                )
                setterBody = CodeBlock.of("prefs.%M { putString(%L, value?.name) }", EDIT_MEMBER, keyRef)
            }
        }
        return PropertySpec.builder(model.name, model.typeName)
            .mutable(true)
            .addModifiers(KModifier.OVERRIDE)
            .getter(FunSpec.getterBuilder().addStatement("%L", getterBody).build())
            .setter(
                FunSpec.setterBuilder()
                    .addParameter("value", model.typeName)
                    .addStatement("%L", setterBody)
                    .build(),
            )
            .build()
    }

    /**
     * 동적 키 함수 구현 생성. (key 가 런타임 파라미터라 property 모델에 안 맞는 prefs 용)
     * 키 = @Key(prefix/postfix) 가 있으면 "prefix" + 첫 파라미터 + "postfix", 없으면 첫 파라미터 그대로.
     * - 반환 Unit + (key) + 이름 remove* → remove: prefs.edit { remove(key) }
     * - 반환 Unit + (key, value) 2개 → setter: prefs.edit { putXxx(key, value) }
     * - 이름 contains* + 키 1개 + Boolean 반환 → prefs.contains(key)
     * - 그 외 getter → prefs.getXxx(key, default). default 는 2번째 파라미터(반환 타입과 동일 시) 또는 타입 zero
     */
    private fun buildFunction(func: KSFunctionDeclaration): FunSpec? {
        val name = func.simpleName.asString()
        val params = func.parameters
        if (params.isEmpty()) {
            logger.error("prefs 함수는 최소 1개(키) 파라미터가 필요합니다: $name", func)
            return null
        }
        val builder = FunSpec.builder(name).addModifiers(KModifier.OVERRIDE)
        params.forEach { p ->
            val typeName = p.type.resolve().toPrefTypeName()
                ?: run { logger.error("지원하지 않는 파라미터 타입: $name(${p.name?.asString()})", func); return null }
            builder.addParameter(p.name?.asString().orEmpty(), typeName)
        }
        val keyName = params.first().name?.asString().orEmpty()
        // 키 = "prefix${첫 파라미터}postfix" 런타임 템플릿. @Key(prefix/postfix) 기본값 "" 라 없으면 빠진다.
        val keyAnnotation = func.annotation(SHORT_KEY)
        // Kotlin 다중달러 리터럴: KotlinPoet %P 템플릿에 런타임 파라미터 참조 "prefix${키파라미터}postfix" 를 그대로 emit 하기 위한 것. (컴파일타임 보간 아님 — 편집 시 유지)
        val keyExpr = CodeBlock.of("%P", $$"$${(keyAnnotation?.arg("prefix") as? String).orEmpty()}${$$keyName}$${(keyAnnotation?.arg("postfix") as? String).orEmpty()}")
        val returnType = func.returnType?.resolve()
        val returnsUnit = returnType == null || returnType.declaration.qualifiedName?.asString() == "kotlin.Unit"

        if (returnsUnit) {
            // 키 1개 = remove(이름 remove* 필수), 키+value 2개 = setter
            if (params.size == 1) {
                if (!name.startsWith("remove")) {
                    logger.error("키만 받는 Unit 함수는 remove 로 해석되며 이름이 remove 로 시작해야 합니다: $name", func)
                    return null
                }
                builder.addStatement("prefs.%M { remove(%L) }", EDIT_MEMBER, keyExpr)
                return builder.build()
            }
            if (params.size != 2) {
                logger.error("setter 는 (key, value) 2개 파라미터만 허용합니다: $name", func)
                return null
            }
            val valueParam = params.last()
            val putFn = valueParam.type.resolve().toPutFunction()
                ?: run { logger.error("지원하지 않는 value 타입: $name", func); return null }
            builder.addStatement("prefs.%M { %L(%L, %L) }", EDIT_MEMBER, putFn, keyExpr, valueParam.name?.asString().orEmpty())
            return builder.build()
        }

        val returnTypeName = returnType.toPrefTypeName()
            ?: run { logger.error("지원하지 않는 반환 타입: $name", func); return null }
        builder.returns(returnTypeName)
        if (name.startsWith("contains") && params.size == 1 && returnType.declaration.qualifiedName?.asString() == "kotlin.Boolean") {
            builder.addStatement("return prefs.contains(%L)", keyExpr)
            return builder.build()
        }
        // getter: default = 2번째 파라미터(반환 타입과 동일 시) 또는 타입 zero
        val defaultArg = params.getOrNull(1)
            ?.takeIf { it.type.resolve().toPrefTypeName() == returnTypeName }
            ?.name?.asString()
        val qualifiedName = returnType.declaration.qualifiedName?.asString()
        when (qualifiedName) {
            "kotlin.Boolean" -> builder.addStatement("return prefs.getBoolean(%L, %L)", keyExpr, defaultArg ?: "false")
            "kotlin.Int" -> builder.addStatement("return prefs.getInt(%L, %L)", keyExpr, defaultArg ?: "0")
            "kotlin.Long" -> builder.addStatement("return prefs.getLong(%L, %L)", keyExpr, defaultArg ?: "0L")
            "kotlin.Float" -> builder.addStatement("return prefs.getFloat(%L, %L)", keyExpr, defaultArg ?: "0f")
            "kotlin.String" -> if (returnType.isMarkedNullable) {
                builder.addStatement("return prefs.getString(%L, %L)", keyExpr, defaultArg ?: "null")
            } else {
                val default = defaultArg ?: "\"\""
                builder.addStatement("return prefs.getString(%L, %L) ?: %L", keyExpr, default, default)
            }
            else -> { logger.error("지원하지 않는 반환 타입: $name", func); return null }
        }
        return builder.build()
    }

    private fun toModel(prop: KSPropertyDeclaration): PropertyModel? {
        val name = prop.simpleName.asString()
        val type = prop.type.resolve()
        val qualifiedName = type.declaration.qualifiedName?.asString()
        val nullable = type.isMarkedNullable

        val keyAnnotation = prop.annotation(SHORT_KEY)
        // key 생략 시 변수명을 그대로 키로 사용하고, prefix/postfix 로 앞뒤를 감싼다(고정 키이므로 컴파일 타임 조합).
        val prefix = (keyAnnotation?.arg("prefix") as? String).orEmpty()
        val postfix = (keyAnnotation?.arg("postfix") as? String).orEmpty()
        val baseKey = (keyAnnotation?.arg("key") as? String)
            .takeUnless { it.isNullOrEmpty() }
            ?: name
        val key = prefix + baseKey + postfix
        // contains/remove/flow 는 opt-in: @Contains / @Remove / @Flow 마커가 붙었을 때만 생성.
        val contains = prop.annotation(SHORT_CONTAINS) != null
        val remove = prop.annotation(SHORT_REMOVE) != null
        val flow = prop.annotation(SHORT_FLOW) != null

        // Set<String> : getStringSet/putStringSet. non-null 기본 emptySet(), nullable 기본 null.
        if (qualifiedName == "kotlin.collections.Set") {
            val arg = type.arguments.firstOrNull()?.type?.resolve()
            if (arg?.declaration?.qualifiedName?.asString() != "kotlin.String") {
                logger.error("Set 는 Set<String> 만 지원합니다: $name", prop)
                return null
            }
            val setType = SET.parameterizedBy(STRING)
            val kind = if (nullable) Kind.STRING_SET_NULLABLE else Kind.STRING_SET
            return PropertyModel(name, key, kind, if (nullable) setType.copy(nullable = true) else setType, CodeBlock.of(""), contains, remove, flow)
        }

        // enum : name(String) 저장, valueOf 복원(runCatching 폴백).
        val decl = type.declaration
        if (decl is KSClassDeclaration && decl.classKind == ClassKind.ENUM_CLASS) {
            val enumType = ClassName(decl.packageName.asString(), decl.simpleName.asString())
            if (nullable) {
                if (prop.annotation(SHORT_ENUM_DEFAULT) != null) {
                    logger.warn("nullable enum 의 @EnumDefault 는 무시되고 null 이 사용됩니다: $name", prop)
                }
                return PropertyModel(name, key, Kind.ENUM_NULLABLE, enumType.copy(nullable = true), CodeBlock.of(""), contains, remove, flow, enumType)
            }
            val defaultConst = (prop.annotation(SHORT_ENUM_DEFAULT)?.arg("value") as? String)
                ?: decl.declarations.filterIsInstance<KSClassDeclaration>()
                    .firstOrNull { it.classKind == ClassKind.ENUM_ENTRY }?.simpleName?.asString()
            if (defaultConst == null) {
                logger.error("enum 에 상수가 없습니다: $name", prop)
                return null
            }
            return PropertyModel(name, key, Kind.ENUM_NONNULL, enumType, CodeBlock.of("%T.%L", enumType, defaultConst), contains, remove, flow, enumType)
        }

        val (kind, typeName, defaultLiteral) = when (qualifiedName) {
            "kotlin.Boolean" -> {
                // @BooleanDefault 미지정 시 false.
                val value = prop.annotation(SHORT_BOOLEAN_DEFAULT)?.arg("value") as? Boolean ?: false
                Triple(Kind.BOOLEAN, BOOLEAN, CodeBlock.of("%L", value))
            }

            "kotlin.Int" -> {
                // @IntDefault 미지정 시 0.
                val value = (prop.annotation(SHORT_INT_DEFAULT)?.arg("value") as? Number)?.toInt() ?: 0
                Triple(Kind.INT, INT, CodeBlock.of("%L", value))
            }

            "kotlin.Long" -> {
                // @LongDefault 미지정 시 0L.
                val value = (prop.annotation(SHORT_LONG_DEFAULT)?.arg("value") as? Number)?.toLong() ?: 0L
                Triple(Kind.LONG, LONG, CodeBlock.of("%L", "${value}L"))
            }

            "kotlin.Float" -> {
                // @FloatDefault 미지정 시 0f.
                val value = (prop.annotation(SHORT_FLOAT_DEFAULT)?.arg("value") as? Number)?.toFloat() ?: 0f
                Triple(Kind.FLOAT, FLOAT, CodeBlock.of("%L", "${value}f"))
            }

            "kotlin.String" -> {
                if (nullable) {
                    // String? → 기본값 null. (@StringDefault 를 줘도 nullable 이므로 무시)
                    if (prop.annotation(SHORT_STRING_DEFAULT) != null) {
                        logger.warn("nullable String 의 @StringDefault 는 무시되고 null 이 사용됩니다: $name", prop)
                    }
                    Triple(Kind.STRING_NULLABLE, STRING.copy(nullable = true), CodeBlock.of(""))
                } else {
                    // String → @StringDefault 미지정 시 "" 사용.
                    val value = prop.annotation(SHORT_STRING_DEFAULT)?.arg("value") as? String ?: ""
                    Triple(Kind.STRING_NONNULL, STRING, CodeBlock.of("%S", value))
                }
            }

            else -> {
                logger.error("지원하지 않는 prefs 타입: $qualifiedName ($name)", prop)
                return null
            }
        }

        return PropertyModel(
            name = name,
            key = key,
            kind = kind,
            typeName = typeName,
            defaultLiteral = defaultLiteral,
            contains = contains,
            remove = remove,
            flow = flow,
        )
    }

    private data class PropertyModel(
        val name: String,
        val key: String,
        val kind: Kind,
        val typeName: TypeName,
        val defaultLiteral: CodeBlock,
        val contains: Boolean,
        val remove: Boolean,
        val flow: Boolean,
        val enumType: ClassName? = null,
    )

    private enum class Kind { BOOLEAN, INT, LONG, FLOAT, STRING_NONNULL, STRING_NULLABLE, STRING_SET, STRING_SET_NULLABLE, ENUM_NONNULL, ENUM_NULLABLE }

    companion object {
        private val SHORT_PREFERENCES = Preferences::class.simpleName!!
        private val SHORT_KEY = Key::class.simpleName!!
        private val SHORT_CONTAINS = Contains::class.simpleName!!
        private val SHORT_REMOVE = Remove::class.simpleName!!
        private val SHORT_FLOW = Flow::class.simpleName!!
        private val SHORT_INT_DEFAULT = IntDefault::class.simpleName!!
        private val SHORT_STRING_DEFAULT = StringDefault::class.simpleName!!
        private val SHORT_LONG_DEFAULT = LongDefault::class.simpleName!!
        private val SHORT_BOOLEAN_DEFAULT = BooleanDefault::class.simpleName!!
        private val SHORT_FLOAT_DEFAULT = FloatDefault::class.simpleName!!
        private val SHORT_ENUM_DEFAULT = EnumDefault::class.simpleName!!

        private val SHARED_PREFERENCES = ClassName("android.content", "SharedPreferences")
        private val CHANGE_LISTENER = SHARED_PREFERENCES.nestedClass("OnSharedPreferenceChangeListener")
        private val ON_CHANGE_LAMBDA = LambdaTypeName.get(
            parameters = arrayOf(SHARED_PREFERENCES, STRING.copy(nullable = true)),
            returnType = UNIT,
        ).copy(nullable = true)
        private val PREFS_RUNTIME = ClassName("dev.eastar.pref.runtime", "PrefsRuntime")
        private val EDIT_MEMBER = MemberName("androidx.core.content", "edit")
        private val KOTLIN_FLOW = ClassName("kotlinx.coroutines.flow", "Flow")
        private val CALLBACK_FLOW = MemberName("kotlinx.coroutines.flow", "callbackFlow")
        private val AWAIT_CLOSE = MemberName("kotlinx.coroutines.channels", "awaitClose")
    }
}

/** 지원 타입(Boolean/Int/Long/Float/String/Unit)을 KotlinPoet TypeName 으로. 미지원이면 null. */
private fun KSType.toPrefTypeName(): TypeName? {
    val base = when (declaration.qualifiedName?.asString()) {
        "kotlin.Boolean" -> BOOLEAN
        "kotlin.Int" -> INT
        "kotlin.Long" -> LONG
        "kotlin.Float" -> FLOAT
        "kotlin.String" -> STRING
        "kotlin.Unit" -> UNIT
        else -> return null
    }
    return if (isMarkedNullable) base.copy(nullable = true) else base
}

/** value 타입 → SharedPreferences.Editor put 함수명. 미지원이면 null. */
private fun KSType.toPutFunction(): String? = when (declaration.qualifiedName?.asString()) {
    "kotlin.Boolean" -> "putBoolean"
    "kotlin.Int" -> "putInt"
    "kotlin.Long" -> "putLong"
    "kotlin.Float" -> "putFloat"
    "kotlin.String" -> "putString"
    else -> null
}
