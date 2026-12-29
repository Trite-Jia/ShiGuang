package cn.home.shiguang.update;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Expose just the validated APK, read-only, via a temporary URI grant to the installer. */
public final class UpdateFile extends ContentProvider {
    static final String MIME="application/vnd.android.package-archive";
    static File apk(Context c){return new File(c.getCacheDir(),"signed-update.apk");}
    static Uri uri(Context c){return Uri.parse("content://"+c.getPackageName()+".updates/ShiGuang.apk");}
    public boolean onCreate(){return true;}
    public String getType(Uri u){return uri(getContext()).equals(u)?MIME:null;}
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!"r".equals(mode)||!uri(getContext()).equals(u))throw new FileNotFoundException();
        return ParcelFileDescriptor.open(apk(getContext()),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u,String[] projection,String selection,String[] args,String order){
        if(!uri(getContext()).equals(u))return null;
        if(projection==null)projection=new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        MatrixCursor cursor=new MatrixCursor(projection);
        MatrixCursor.RowBuilder row=cursor.newRow();
        for(String col:projection){
            if(OpenableColumns.DISPLAY_NAME.equals(col))row.add("ShiGuang.apk");
            else if(OpenableColumns.SIZE.equals(col))row.add(apk(getContext()).length());
            else row.add(null);
        }
        return cursor;
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
