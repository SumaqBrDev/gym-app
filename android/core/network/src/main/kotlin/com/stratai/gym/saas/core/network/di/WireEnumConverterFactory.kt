package com.stratai.gym.saas.core.network.di

import java.lang.reflect.Type
import retrofit2.Converter
import retrofit2.Retrofit

/**
 * Sends an enum used as a path or query parameter as its wire value. Retrofit would use `toString()`, which is the
 * constant's name (`MONTHLY_PROGRESS`), while the generated enums carry the value the server accepts (`monthlyProgress`)
 * in their `value` property. Anything that is not such an enum is left to the next converter.
 */
internal object WireEnumConverterFactory : Converter.Factory() {
    override fun stringConverter(type: Type, annotations: Array<out Annotation>, retrofit: Retrofit): Converter<*, String>? {
        val enumClass = (type as? Class<*>)?.takeIf { it.isEnum } ?: return null
        val getter = runCatching { enumClass.getMethod("getValue") }.getOrNull()?.takeIf { it.returnType == String::class.java } ?: return null
        return Converter<Any, String> { constant -> getter.invoke(constant) as String }
    }
}
