package cn.heartdiary.m1.lab

import cn.heartdiary.m1.lab.data.DisposableReadCache
import cn.heartdiary.m1.lab.data.DraftBoxData
import cn.heartdiary.m1.lab.data.FavoriteData
import cn.heartdiary.m1.lab.data.PageData
import cn.heartdiary.m1.lab.data.SecurityData

/** The composition surface. Consumers receive only their specific interface. */
internal interface AppPageData:PageData,DisposableReadCache,DraftBoxData,FavoriteData,SecurityData
