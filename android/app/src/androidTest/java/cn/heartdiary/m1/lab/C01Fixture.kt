package cn.heartdiary.m1.lab
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
internal object C01Fixture {
 val context get()=InstrumentationRegistry.getInstrumentation().targetContext
 fun password(role:String)=JSONObject(File(context.filesDir,"test-credentials.json").readText()).getString(role)
 fun hash(text:String)=MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString(""){"%02x".format(it)}
 fun file(name:String):File {val chain=InstrumentationRegistry.getArguments().getString("chainId","");check(chain.isEmpty()||chain.matches(Regex("[a-f0-9]{6}")));return File(context.filesDir,(if(chain.isEmpty())"" else "$chain-")+name)}
 fun safe(name:String,data:JSONObject){file(name).writeText(data.toString())}
 fun waitFor(name:String){val f=file(name);val deadline=System.nanoTime()+120_000_000_000;while(!f.exists()){check(System.nanoTime()<deadline){"HOST_CONTINUATION_TIMEOUT"};Thread.sleep(100)}}
}
/** Same bound device login at the real server, deliberately leaving the client's old session untouched. */
internal suspend fun LabEngine.invalidateRemoteSessionForTest(password:String){
 val account=checkNotNull(state.value.accountKey);val reply=api.call("POST","/api/v1/login",body=sessions.loginInput(account,password).toString());check(reply.status==200){"REMOTE_REAUTH_FAILED"}
}
