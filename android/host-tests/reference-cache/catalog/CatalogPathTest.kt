package cn.heartdiary.m1.lab.data

import cn.heartdiary.m1.lab.sync.allowedLabApiPath

fun main(){
 check(allowedLabApiPath("GET","/api/v2/catalogs?media=1")){"The catalog manifest opt-in GET must be accepted"}
 check(allowedLabApiPath("GET","/api/v2/catalogs"))
 for(path in listOf("/api/v2/catalogs?media=0","/api/v2/catalogs?media=1&x=1","/api/v2/catalogs?media=1&media=1","/api/v2/catalogs?media=%31")){
  check(!allowedLabApiPath("GET",path)){"Unexpected path accepted: $path"}
 }
 for(method in listOf("POST","PUT","PATCH","DELETE","HEAD"))check(!allowedLabApiPath(method,"/api/v2/catalogs?media=1"))
 println("PASS catalog manifest GET path and exact opt-in")
}
