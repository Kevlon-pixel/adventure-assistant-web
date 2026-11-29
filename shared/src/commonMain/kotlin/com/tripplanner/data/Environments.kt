package com.tripplanner.data

/** Сервер, на который можно перевести приложение: название для человека и адрес. */
data class ServerEnvironment(val name: String, val url: String)

/**
 * Разбирает список окружений, зашитый в сборку: по одному на строку (или через «;»),
 * в виде «Название=адрес». Пустые строки, строки-комментарии с «#» и строки без
 * адреса http(s) пропускаются — опечатка в списке не должна ломать приложение.
 */
fun parseEnvironments(raw: String): List<ServerEnvironment> = raw.split('\n', ';')
    .map(String::trim)
    .filter { it.isNotEmpty() && !it.startsWith("#") }
    .mapNotNull { line ->
        val name = line.substringBefore('=', "").trim()
        val url = line.substringAfter('=', "").trim().trimEnd('/')
        if (name.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
            null
        } else {
            ServerEnvironment(name, url)
        }
    }
    .distinctBy { it.url }

/** Окружения этой сборки. Список пуст, если при сборке его не задали. */
val buildEnvironments: List<ServerEnvironment> by lazy { parseEnvironments(BUILD_ENVIRONMENTS) }

/** Название окружения с таким адресом либо сам адрес, если он не из списка. */
fun serverTitle(url: String, environments: List<ServerEnvironment> = buildEnvironments): String =
    environments.firstOrNull { it.url == url.trim().trimEnd('/') }?.name ?: url
