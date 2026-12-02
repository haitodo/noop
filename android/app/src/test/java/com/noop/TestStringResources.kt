package com.noop

import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/** Reads plain string resources for JVM tests of formatters that run without Android. */
internal fun testStringLookup(locale: Locale, vararg files: String): (Int, Array<out Any>) -> String {
    val res = listOf("src/main/res", "app/src/main/res", "android/app/src/main/res")
        .map(::File).first { it.isDirectory }
    val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
    val values = mutableMapOf<String, String>()
    val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
    for (dir in listOf("values", "values-${locale.language}")) {
        for (file in files) {
            val xml = res.resolve("$dir/$file.xml")
            if (!xml.isFile) continue
            val strings = parser.parse(xml).getElementsByTagName("string")
            for (i in 0 until strings.length) {
                val string = strings.item(i) as Element
                values[string.getAttribute("name")] = string.textContent
                    .replace("\\n", "\n").replace("\\'", "'").replace("\\\"", "\"")
            }
        }
    }
    return { id, args ->
        val value = values.getValue(names.getValue(id))
        val template = if (value.startsWith("@string/")) values.getValue(value.removePrefix("@string/")) else value
        if (args.isEmpty()) template else String.format(locale, template, *args)
    }
}
