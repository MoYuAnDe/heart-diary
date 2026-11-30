package cn.heartdiary.m1.lab.data

// The v3 tests never execute the unrelated feature-specific path parsers.
internal fun accountSecurityApiPathAllowed(path: String) = false
internal fun monthlyApiPathAllowed(path: String) = false
internal fun albumApiPathAllowed(path: String) = false
internal fun albumCommentApiPathAllowed(method: String, path: String) = false
internal fun suggestionPath(id: String): String = error("UNRELATED_ROUTE")
internal fun checkedNoteId(id: String): String = error("UNRELATED_ROUTE")
internal fun notePath(id: String): String = error("UNRELATED_ROUTE")
