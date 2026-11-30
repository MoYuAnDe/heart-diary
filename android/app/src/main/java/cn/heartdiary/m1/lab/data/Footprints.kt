package cn.heartdiary.m1.lab.data

import org.json.JSONObject

internal const val footprintsPath = "/api/v2/footprints"
internal fun visitedCityPath(code: String): String {
    require(code.matches(Regex("[0-9]{6}")))
    return "$footprintsPath/cities/$code"
}

private const val cityDiaryCursorLimit = 2_048
private val cityDiaryPath = Regex("""$footprintsPath/cities/[0-9]{6}/entries(?:[?]cursor=([A-Za-z0-9_-]+\.[A-Za-z0-9_-]{43}))?""")

internal fun visitedCityEntriesPath(code: String, cursor: String? = null): String {
    val route = "${visitedCityPath(code)}/entries"
    return (if (cursor == null) route else "$route?cursor=$cursor").also {
        require(footprintsApiPathAllowed("GET", it))
    }
}

internal fun photoLocationPath(id: String) = albumPath(id) + "/location"

internal fun photoLocationLabel(location: JSONObject): String {
    val city = location.optJSONObject("city")?.let { albumString(it,"name") }
    return listOfNotNull(city,albumString(location,"place"),albumString(location,"address"))
        .filter(String::isNotBlank).distinct().joinToString(" · ").ifBlank { "城市待确认" }
}

internal fun footprintsApiPathAllowed(method: String, path: String): Boolean {
    if (path == footprintsPath) return method == "GET"
    if (path.matches(Regex("$footprintsPath/cities/[0-9]{6}"))) return method in setOf("GET","PUT","DELETE")
    if (path.matches(Regex("$footprintsPath/cities/[0-9]{6}[?]after=[0-9]{1,9}"))) return method == "GET"
    if (method == "GET" && path.length <= "$footprintsPath/cities/000000/entries?cursor=".length + cityDiaryCursorLimit) {
        cityDiaryPath.matchEntire(path)?.let { return it.groupValues[1].length <= cityDiaryCursorLimit }
    }
    val scan = path.endsWith("/location/scan")
    val suffix = if (scan) "/location/scan" else "/location"
    return path.startsWith("/api/v2/album/") && path.endsWith(suffix) &&
        albumApiPathAllowed(path.removeSuffix(suffix)) &&
        (if (scan) method == "POST" else method in setOf("GET","PUT"))
}
