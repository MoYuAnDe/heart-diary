package cn.heartdiary.m1.lab;
import android.app.Activity;
import android.os.Bundle;
import java.io.*;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;
/** Shell DUMP permission gates initial grant; only the fixed synthetic target is supported. */
public final class KnownImageControlActivity extends Activity {
 @Override public void onCreate(Bundle saved){super.onCreate(saved);String op=getIntent().getStringExtra("op");Bundle b=KnownImageProvider.control(this,op);try(FileOutputStream out=new FileOutputStream(new File(getFilesDir(),"provider-control-result.json"))){out.write(new JSONObject().put("op",op).put("ok",b.getBoolean("ok")).put("uri",b.getString("uri")).toString().getBytes(StandardCharsets.UTF_8));}catch(Exception e){throw new IllegalStateException("SYNTHETIC_CONTROL_RESULT",e);}finish();}
}
