package cn.heartdiary.m1.lab.data

class TrashPreview
fun checkedEntryId(id: String) = id.also { require(it.matches(Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,79}"))) }
fun checkedAlbumId(id: String) = checkedEntryId(id)
fun checkedCommentId(id: String) = checkedEntryId(id)
fun checkedNoteId(id: String) = checkedEntryId(id)
fun checkedSuggestionId(id: String) = checkedEntryId(id)
fun checkedMoodDate(id: String) = id.also { require(StoryReadingPolicy.date(it) != null) }
