package cn.heartdiary.m1.lab.ui

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.absoluteValue

internal fun sitesDailyGreeting(role:String,name:String,today:LocalDate):String {
    val greetings=when(role){
        "peng"->listOf("今天也有在好好喜欢她。","平常的小事，也想讲给她听。","今天，给彼此留一点时间。",
            "忙完以后，来这里坐一会儿。","又是有她在心里的一天。","今天的小日子，慢慢过。")
        "ping"->listOf("今天也有他在心里。","有什么小事，想悄悄告诉他？","普通的一天，也值得被记住。",
            "今天，也留一点温柔给自己。","不着急，把今天慢慢说给他听。","来这里，留下一点今天的你。")
        else->return "把平凡的日子，过成我们喜欢的样子。"
    }
    val day=ChronoUnit.DAYS.between(LocalDate.of(2026,1,1),today).absoluteValue
    return "$name，${greetings[(day%greetings.size).toInt()]}"
}
