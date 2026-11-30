package cn.heartdiary.m1.lab;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Test APK only. Framework-only Java also runs in the provider's separate process. */
public final class KnownImageProvider extends DocumentsProvider {
 public static final String AUTHORITY=BuildConfig.APPLICATION_ID+".test.documents",TARGET=BuildConfig.APPLICATION_ID;
 private static final List<String> IDS=Arrays.asList("png","jpg","slow-jpg","transformed-png","m2-0","m2-1","m2-2","m2-3","m2-4","m2-5","m2-6","m2-7","m2-8-jpg","catalog-alpha-png","catalog-static-webp","catalog-jpeg","layout26-0","layout26-1","layout26-2","layout26-3","layout26-4","layout26-5","layout26-6","layout26-7","layout26-8");
 public static Uri uri(String id){if(!IDS.contains(id))throw new IllegalArgumentException("SYNTHETIC_DOCUMENT_ID");return DocumentsContract.buildDocumentUri(AUTHORITY,id);}
 public static File source(Context c,String id){uri(id);if(id.startsWith("layout26-"))return new File(c.getFilesDir(),id+".png");if(id.startsWith("catalog-"))return new File(c.getFilesDir(),id+".bin");if(id.startsWith("m2-"))return new File(c.getFilesDir(),"synthetic-"+id.substring(3,4)+(id.endsWith("jpg")?".jpg":".png"));return new File(c.getFilesDir(),id.equals("transformed-png")?"transformed.png":"known-grid."+(id.endsWith("jpg")?"jpg":"png"));}
 public static Bundle control(Context c,String op){
  String[] parts=op.split(":");String command=parts[0],id=parts.length==2?parts[1]:"png";Uri u=uri(id);File marker=new File(c.getFilesDir(),"revoked-"+id);
  if(command.equals("grant")){if(marker.exists()&&!marker.delete())throw new IllegalStateException("SYNTHETIC_MARKER_CLEAR");c.grantUriPermission(TARGET,u,Intent.FLAG_GRANT_READ_URI_PERMISSION);}
  else if(command.equals("revoke")){c.revokeUriPermission(u,Intent.FLAG_GRANT_READ_URI_PERMISSION);try(FileOutputStream o=new FileOutputStream(marker)){o.write("revoked".getBytes(StandardCharsets.UTF_8));}catch(IOException e){throw new IllegalStateException("SYNTHETIC_MARKER_WRITE",e);}}
  else throw new IllegalArgumentException("UNKNOWN_SYNTHETIC_CONTROL");
  Bundle b=new Bundle();b.putBoolean("ok",true);b.putString("op",op);b.putString("uri",u.toString());return b;
 }
 @Override public boolean onCreate(){getContext().getFilesDir().mkdirs();return true;}
 @Override public Cursor queryRoots(String[] projection){
  String[] cols=projection!=null?projection:new String[]{DocumentsContract.Root.COLUMN_ROOT_ID,DocumentsContract.Root.COLUMN_DOCUMENT_ID,DocumentsContract.Root.COLUMN_TITLE,DocumentsContract.Root.COLUMN_FLAGS,DocumentsContract.Root.COLUMN_MIME_TYPES,DocumentsContract.Root.COLUMN_ICON};
  Map<String,Object> v=new HashMap<>();v.put(DocumentsContract.Root.COLUMN_ROOT_ID,"synthetic");v.put(DocumentsContract.Root.COLUMN_DOCUMENT_ID,"root");v.put(DocumentsContract.Root.COLUMN_TITLE,"M1 synthetic");v.put(DocumentsContract.Root.COLUMN_FLAGS,DocumentsContract.Root.FLAG_LOCAL_ONLY|DocumentsContract.Root.FLAG_SUPPORTS_IS_CHILD);v.put(DocumentsContract.Root.COLUMN_MIME_TYPES,"image/png\nimage/jpeg\nimage/webp");v.put(DocumentsContract.Root.COLUMN_ICON,android.R.drawable.ic_menu_gallery);MatrixCursor result=new MatrixCursor(cols);Object[] row=new Object[cols.length];for(int i=0;i<cols.length;i++)row[i]=v.get(cols[i]);result.addRow(row);return result;
 }
 private String[] columns(String[] projection){return projection!=null?projection:new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_FLAGS};}
 private Object[] row(String id,String[] cols){
  File file=id.equals("root")?null:source(getContext(),id);Map<String,Object> v=new HashMap<>();v.put(DocumentsContract.Document.COLUMN_DOCUMENT_ID,id);v.put(DocumentsContract.Document.COLUMN_DISPLAY_NAME,id.equals("root")?"M1 synthetic":id.equals("slow-jpg")?"slow-copy.jpg":id.equals("transformed-png")?"transformed.png":"known-grid."+id);v.put(DocumentsContract.Document.COLUMN_MIME_TYPE,id.equals("root")?DocumentsContract.Document.MIME_TYPE_DIR:id.endsWith("webp")?"image/webp":id.endsWith("jpg")||id.endsWith("jpeg")?"image/jpeg":"image/png");v.put(DocumentsContract.Document.COLUMN_SIZE,file!=null?file.length():0L);v.put(DocumentsContract.Document.COLUMN_FLAGS,0);Object[] r=new Object[cols.length];for(int i=0;i<cols.length;i++)r[i]=v.get(cols[i]);return r;
 }
 @Override public Cursor queryDocument(String id,String[] projection){if(!id.equals("root"))uri(id);String[] cols=columns(projection);MatrixCursor result=new MatrixCursor(cols);result.addRow(row(id,cols));return result;}
 @Override public Cursor queryChildDocuments(String parent,String[] projection,String order){if(!parent.equals("root"))throw new IllegalArgumentException("SYNTHETIC_ROOT");String[] cols=columns(projection);MatrixCursor result=new MatrixCursor(cols);for(String id:IDS)if(source(getContext(),id).isFile())result.addRow(row(id,cols));return result;}
 @Override public boolean isChildDocument(String parent,String id){return parent.equals("root")&&IDS.contains(id);}
 @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal)throws FileNotFoundException{
  if(!mode.equals("r"))throw new FileNotFoundException("SYNTHETIC_READ_ONLY");uri(id);if(new File(getContext().getFilesDir(),"revoked-"+id).exists())throw new SecurityException("SYNTHETIC_URI_REVOKED");File source=source(getContext(),id);if(!source.isFile())throw new FileNotFoundException("SYNTHETIC_SOURCE_NOT_PROVISIONED");
  if(!id.equals("slow-jpg"))return ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY);
  try{ParcelFileDescriptor[] pipe=ParcelFileDescriptor.createReliablePipe();new Thread(()->{try(InputStream in=new FileInputStream(source);OutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])){byte[] b=new byte[8192];for(;;){if(signal!=null)signal.throwIfCanceled();int n=in.read(b);if(n<0)break;out.write(b,0,n);out.flush();Thread.sleep(30);}}catch(Exception ignored){try{pipe[1].close();}catch(IOException suppressed){}}}).start();return pipe[0];}catch(IOException e){throw new FileNotFoundException("SYNTHETIC_PIPE_UNAVAILABLE");}
 }
 @Override public Bundle call(String method,String arg,Bundle extras){if(!method.equals("m1-control"))return super.call(method,arg,extras);if(getContext().getPackageManager().checkSignatures(Binder.getCallingUid(),android.os.Process.myUid())!=PackageManager.SIGNATURE_MATCH)throw new SecurityException("SYNTHETIC_CONTROL_IDENTITY");return control(getContext(),arg);}
}
