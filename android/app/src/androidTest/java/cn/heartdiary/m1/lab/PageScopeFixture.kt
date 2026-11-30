package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.ui.DiaryScreenModel

internal fun setFixturePageNonce(screen:DiaryScreenModel,nonce:String) {
    val navigation=DiaryScreenModel::class.java.getDeclaredField("navigation").apply{isAccessible=true}.get(screen)
    navigation.javaClass.getDeclaredField("nonce").apply{isAccessible=true}.set(navigation,nonce)
}
