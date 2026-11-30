package cn.heartdiary.m1.lab.auth

import cn.heartdiary.m1.lab.data.AccountRow

internal class MediaSession(val account:AccountRow,val token:String) {
 override fun toString()="MediaSession(protected)"
}
