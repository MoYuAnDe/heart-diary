package cn.heartdiary.m1.lab.data

/** Select the forms affected by the editor's "fill missing dates" action. */
internal fun undatedAlbumForms(forms:List<AlbumForm>,editable:(AlbumForm)->Boolean):List<AlbumForm> =
 forms.filter{it.precision=="unknown"&&it.date.isBlank()&&editable(it)}
