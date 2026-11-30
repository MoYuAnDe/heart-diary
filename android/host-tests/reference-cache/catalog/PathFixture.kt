package cn.heartdiary.m1.lab.data

internal fun allowedDiaryReadPath(method:String,path:String)=false
internal fun accountSecurityApiPathAllowed(path:String)=false
internal fun monthlyApiPathAllowed(path:String)=false
internal fun albumApiPathAllowed(path:String)=false
internal fun albumCommentApiPathAllowed(method:String,path:String)=false
internal fun suggestionPath(id:String)="/api/v2/suggestions/$id"
internal fun checkedNoteId(id:String)=id
internal fun notePath(id:String)="/api/v2/small-notes/$id"
internal fun cacheDigest(s:String)=java.security.MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString(""){"%02x".format(it)}
internal val missingPrivateRead=setOf(401,403,404,409,410,412,426)
