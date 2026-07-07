package dev.eastar.pref.processor

import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation

/** 선언에 붙은 애너테이션을 단순명으로 조회한다. (SOURCE retention이라 shortName 매칭으로 충분) */
internal fun KSAnnotated.annotation(shortName: String): KSAnnotation? =
    annotations.firstOrNull { it.shortName.asString() == shortName }

internal fun KSAnnotation.arg(name: String): Any? =
    arguments.firstOrNull { it.name?.asString() == name }?.value
