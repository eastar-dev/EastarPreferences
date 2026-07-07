package dev.eastar.pref.processor

import dev.eastar.pref.annotation.DataStore
import dev.eastar.pref.annotation.Preferences
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration

class PreferencesProcessor(environment: SymbolProcessorEnvironment) : SymbolProcessor {
    private val codeGenerator = environment.codeGenerator
    private val logger = environment.logger
    private val sharedPrefsGenerator = SharedPreferencesGenerator(codeGenerator, logger)
    private val dataStoreGenerator = DataStorePreferencesGenerator(codeGenerator, logger)

    override fun process(resolver: Resolver): List<KSAnnotated> {
        resolver.getSymbolsWithAnnotation(ANNOTATION_PREFERENCES)
            .filterIsInstance<KSClassDeclaration>()
            .forEach { decl ->
                if (decl.classKind == ClassKind.INTERFACE) {
                    sharedPrefsGenerator.generate(decl)
                } else {
                    logger.error("@Preferences 는 interface 에만 붙일 수 있습니다: ${decl.simpleName.asString()}", decl)
                }
            }
        resolver.getSymbolsWithAnnotation(ANNOTATION_DATASTORE)
            .filterIsInstance<KSClassDeclaration>()
            .forEach { decl ->
                if (decl.classKind == ClassKind.INTERFACE) {
                    dataStoreGenerator.generate(decl)
                } else {
                    logger.error("@DataStore 는 interface 에만 붙일 수 있습니다: ${decl.simpleName.asString()}", decl)
                }
            }
        return emptyList()
    }

    companion object {
        private val ANNOTATION_PREFERENCES = Preferences::class.qualifiedName!!
        private val ANNOTATION_DATASTORE = DataStore::class.qualifiedName!!
    }
}
