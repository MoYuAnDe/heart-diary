package cn.heartdiary.m1.lab.data

fun main(){
 val forms=listOf(
  AlbumForm("unknown","batch"),
  AlbumForm("day","batch",date="2026-11-01",precision="day"),
  AlbumForm("month","batch",date="2026-10",precision="month"),
  AlbumForm("year","batch",date="2025",precision="year"),
  AlbumForm("in-progress","batch",precision="day"),
  AlbumForm("pending","batch",frozen="operation",phase="PENDING"),
  AlbumForm("saved","batch",phase="SAVED"),
  AlbumForm("read-only","batch"),
  AlbumForm("inconsistent","batch",date="2024")
 )
 val selected=undatedAlbumForms(forms){it.frozen==null&&it.phase=="EDIT"&&it.id!="read-only"}
 val updated=forms.map{if(it in selected)it.copy(date="2026-11-13",precision="day")else it}
 check(updated.drop(1)==forms.drop(1)){"Filling missing dates changed existing, incomplete, locked or read-only photos: ${selected.map{it.id}}"}
 check(updated.first().date=="2026-11-13"&&updated.first().precision=="day")
 check(undatedAlbumForms(forms){false}.isEmpty())
 check(undatedAlbumForms(updated){true}.none{it.id=="unknown"})
 check(undatedAlbumForms(emptyList()){true}.isEmpty())
 println("PASS: mixed batch preserves existing/partial dates, permissions and pending writes; empty and already-filled batches are safe")
}
