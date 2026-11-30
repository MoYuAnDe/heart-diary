package cn.heartdiary.m1.lab.data

fun main(){
 val a=ThumbnailIdentity("A","epoch-1","device-1","page-1","entry-A",7,"attachment-1","asset-1",0)
 val wrong=listOf(a.copy(account="B"),a.copy(epoch="epoch-2"),a.copy(device="device-2"),a.copy(page="page-2"),a.copy(entryId="entry-B"),a.copy(revision=8),a.copy(attachmentId="attachment-2"),a.copy(assetId="asset-2"),a.copy(sortOrder=1),null)
 val names=listOf("account","epoch","device","page ABA","another entry","entry revision","attachment","asset","ordered position","removed row")
 var failures=0;var n=0
 for(i in wrong.indices){n++;if(canPublishThumbnail(a,wrong[i],0,0)){failures++;println("not ok $n - late thumbnail rejected after ${names[i]}")}else println("ok $n - late thumbnail rejected after ${names[i]}")}
 n++;if(canPublishThumbnail(a,a,0,1)){failures++;println("not ok $n - previous retry must lose publication authority")}else println("ok $n - previous retry must lose publication authority")
 n++;check(canPublishThumbnail(a,a,1,1));println("ok $n - matching row and current retry can publish")
 println("1..$n");check(failures==0){"$failures/$n thumbnail publication checks failed"}
}
