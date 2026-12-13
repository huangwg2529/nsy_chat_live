package local.replive.replay;

import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** 真实存档的私有副本通过Android目录接口驱动实际导入器，现用状态完全隔离。 */
final class ReplaySourceInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplaySourceInstrumentTests(Instrumentation runner){this.runner=runner;}
    private interface Checked {void run() throws Exception;}
    private static final class IsolatedContext extends ContextWrapper {
        final File files,cache;final String prefix;final Set<String> names=new LinkedHashSet<>();
        IsolatedContext(Context base,File root,String token){super(base);files=new File(root,"client/files");cache=new File(root,"client/cache");prefix="source-test-"+token+"-";files.mkdirs();cache.mkdirs();}
        @Override public Context getApplicationContext(){return this;}
        @Override public File getFilesDir(){return files;}
        @Override public File getCacheDir(){return cache;}
        @Override public SharedPreferences getSharedPreferences(String name,int mode){names.add(prefix+name);return super.getSharedPreferences(prefix+name,mode);}
        void clearPreferences(){for(String name:names)if(!getBaseContext().deleteSharedPreferences(name))throw new AssertionError("Cannot remove owned test preferences");}
    }
    String run() throws Exception {
        Context app=runner.getTargetContext();String token=UUID.randomUUID().toString().replace("-","");
        File root=ReplaySourceTestProvider.root(app,token);check(root.mkdirs(),"unique private fixture directory is created");
        IsolatedContext isolated=new IsolatedContext(app,root,token);ReplaySourceTestProvider.State provider=ReplaySourceTestProvider.register(token);
        boolean previousImport=ReplayAlarm.importing;
        try {
            ReplayAlarm.importing=true;
            Map<String,Map<String,?>> saved=new HashMap<>();for(String name:new String[]{"offline_replay","offline_replay.read","offline_source"})saved.put(name,new HashMap<>(app.getSharedPreferences(name,0).getAll()));
            File current=new File(app.getFilesDir(),"replay/replay.db");String originalCanonical=hash(current);Uri originalTree=SAFSource.selected(app);
            check(originalTree!=null,"a real source directory has already been authorized");
            String authority=app.getPackageName()+".test_archive";android.content.pm.ProviderInfo info=app.getPackageManager().resolveContentProvider(authority,0);
            check(info!=null && "android.permission.MANAGE_DOCUMENTS".equals(info.readPermission) && "android.permission.MANAGE_DOCUMENTS".equals(info.writePermission) && info.grantUriPermissions,"debug provider requires system document permissions");
            try(Cursor roots=app.getContentResolver().query(DocumentsContract.buildRootsUri(authority),null,null,null,null)){check(roots!=null && roots.getCount()==0,"private fixtures are not offered by the document picker");}
            File full=new File(root,"full.db"),older=new File(root,"older.db"),a=new File(root,"a"),b=new File(root,"b");check(a.mkdir() && b.mkdir(),"two owned source directories are created");
            Uri treeA=tree(app,token,"a"),treeB=tree(app,token,"b");ReplayState state=new ReplayState(isolated);
            rejected(() -> SAFSource.refresh(isolated,treeA,true),"missing first archive does not import");
            check(!state.started() && !database(isolated).exists() && SAFSource.selected(isolated)==null,"first failed import does not start day1 or activate a directory");
            String sourceHash=copySource(app,originalTree,"sqlite.db",full);
            long fullCount,max,minimum;int fullDuration;String fullVersion;
            try(SQLiteDatabase db=read(current)){fullCount=scalar(db,"SELECT COUNT(*) FROM messages");max=scalar(db,"SELECT MAX(source_time)/1000 FROM messages");minimum=scalar(db,"SELECT MIN(source_time)/1000 FROM messages");fullDuration=Integer.parseInt(value(db,"SELECT value FROM meta WHERE key='duration_days'"));fullVersion=value(db,"SELECT value FROM meta WHERE key='data_version'");}
            check(fullDuration>=4,"real archive spans at least four days");copy(full,older);
            long lastDay=Math.floorDiv(max+32400,86400)*86400-32400;
            try(SQLiteDatabase db=SQLiteDatabase.openDatabase(older.getAbsolutePath(),null,SQLiteDatabase.OPEN_READWRITE)){db.execSQL("DELETE FROM chat_messages WHERE send_time>=?",new Object[]{lastDay});}
            copy(older,new File(a,"sqlite.db"));String olderHash=hash(new File(a,"sqlite.db"));Uri sourceDocument=SAFSource.find(isolated,treeA,"sqlite.db").uri;
            rejected(() -> {try(OutputStream output=app.getContentResolver().openOutputStream(sourceDocument,"w")){}},"provider forbids source file writes");
            check(olderHash.equals(hash(new File(a,"sqlite.db"))),"rejected source write leaves fixture bytes unchanged");
            SAFSource.Result imported=SAFSource.refresh(isolated,treeA,true);activate(isolated,imported);
            check(imported.changed && !imported.resetRequired && state.started(),"first valid provider import starts day1");
            check(state.frame(fullDuration).day==0 && state.loop(),"first import uses day1 and default loop");
            int oldDuration;ReplayData.Room selected=null;ReplayData.Message read=null;
            try(ReplayData data=new ReplayData(isolated)){
                oldDuration=data.duration;check(oldDuration<fullDuration && count(isolated)<fullCount,"older fixture is only a genuine history subset");
                SharedPreferences clock=isolated.getSharedPreferences("offline_replay",0);
                check(clock.edit().putLong("anchor_day",ReplayClock.japanDay(System.currentTimeMillis())).putLong("offset_days",2L*oldDuration+2).commit(),"third-pass progress commits");
                ReplayClock.Frame frame=state.frame(oldDuration);
                for(ReplayData.Room room:data.rooms()){List<ReplayData.Message> due=data.messages(room.id,frame,null,1);if(!due.isEmpty()){selected=room;read=due.get(0);break;}}
                check(selected!=null && state.markRead(selected.id,read,frame),"real due owner cursor is persisted before update");
            }
            long anchor=isolated.getSharedPreferences("offline_replay",0).getLong("anchor_day",-1);
            copy(full,new File(a,"sqlite.db"));provider.mode(ReplaySourceTestProvider.Mode.UNKNOWN_METADATA);
            SAFSource.Result appended=SAFSource.refresh(isolated,treeA,false);activate(isolated,appended);
            check(appended.changed && !appended.resetRequired,"same-tree full archive append is detected without metadata");
            try(ReplayData data=new ReplayData(isolated)){
                ReplayClock.Frame frame=state.frame(data.duration);ReplayReadState.Cursor cursor=state.readCursor(selected.id,frame);
                check(data.duration==fullDuration && data.version.equals(fullVersion) && count(isolated)==fullCount,"full conversion matches the existing real archive identity and count");
                check(frame.day==2 && frame.cycle==2 && isolated.getSharedPreferences("offline_replay",0).getLong("anchor_day",-1)==anchor,"duration growth retains current day, pass and anchor");
                check(cursor!=null && cursor.id==read.id && cursor.day==read.day && cursor.second==read.second,"same-source update retains the complete read watermark");
            }
            String canonical=hash(database(isolated));int opens=provider.opens.get();
            check(!SAFSource.refresh(isolated,treeA,false).changed && provider.opens.get()==opens+2 && canonical.equals(hash(database(isolated))),"unknown source metadata uses two hashes and keeps identical canonical data");
            provider.mode(ReplaySourceTestProvider.Mode.NORMAL);check(!SAFSource.refresh(isolated,treeA,false).changed,"unchanged source populates stable metadata");opens=provider.opens.get();
            check(!SAFSource.refresh(isolated,treeA,false).changed && provider.opens.get()==opens,"reliable unchanged source metadata avoids rereading the database");
            media(app,isolated,originalTree,a,root,provider);
            Map<String,?> sourcePrefs=new HashMap<>(isolated.getSharedPreferences("offline_source",0).getAll());Map<String,?> clockPrefs=new HashMap<>(isolated.getSharedPreferences("offline_replay",0).getAll());
            Map<String,?> readPrefs=new HashMap<>(isolated.getSharedPreferences("offline_replay.read",0).getAll());
            write(new File(a,"sqlite.db"),new byte[128]);rejected(() -> SAFSource.refresh(isolated,treeA,true),"corrupt database is rejected");unchanged(isolated,canonical,sourcePrefs,clockPrefs,fullCount);
            copy(full,new File(a,"sqlite.db"));File wal=new File(a,"sqlite.db-wal");write(wal,new byte[]{1});
            rejected(() -> SAFSource.refresh(isolated,treeA,true),"nonempty WAL is rejected before import");unchanged(isolated,canonical,sourcePrefs,clockPrefs,fullCount);check(wal.delete(),"owned WAL fixture is removed");
            provider.mode(ReplaySourceTestProvider.Mode.DENIED);rejected(() -> SAFSource.refresh(isolated,treeA,true),"provider permission failure is reported");provider.mode(ReplaySourceTestProvider.Mode.NORMAL);unchanged(isolated,canonical,sourcePrefs,clockPrefs,fullCount);
            File held=new File(a,"sqlite.held");check(new File(a,"sqlite.db").renameTo(held),"owned source is hidden for missing-file check");
            rejected(() -> SAFSource.refresh(isolated,treeA,true),"missing sqlite.db is rejected");check(held.renameTo(new File(a,"sqlite.db")),"owned source is restored");unchanged(isolated,canonical,sourcePrefs,clockPrefs,fullCount);
            copy(older,new File(a,"changing-copy.db"));provider.mode(ReplaySourceTestProvider.Mode.CHANGING);
            rejected(() -> SAFSource.refresh(isolated,treeA,true),"two different source reads are rejected");provider.mode(ReplaySourceTestProvider.Mode.NORMAL);unchanged(isolated,canonical,sourcePrefs,clockPrefs,fullCount);
            SAFSource.Result recovered=SAFSource.refresh(isolated,treeA,true);activate(isolated,recovered);
            check(recovered.changed && !recovered.resetRequired && state.frame(fullDuration).day==2 && state.frame(fullDuration).cycle==2,"valid retry recovers from source errors without resetting progress");
            check(readPrefs.equals(isolated.getSharedPreferences("offline_replay.read",0).getAll()),"source failures and valid retry retain all read watermarks");
            copy(full,new File(b,"sqlite.db"));SAFSource.Result switched=SAFSource.refresh(isolated,treeB,false);activate(isolated,switched);
            check(switched.changed && switched.resetRequired && state.frame(fullDuration).day==0 && state.frame(fullDuration).cycle==0,"changing directory resets even when source bytes are identical");
            check(state.readCursor(selected.id,state.frame(fullDuration))==null && treeB.equals(SAFSource.selected(isolated)),"directory change clears old cursor and activates the new source");
            state.advance();long firstNextDay=Math.floorDiv(minimum+32400,86400)*86400-32400+86400;
            try(SQLiteDatabase db=SQLiteDatabase.openDatabase(new File(b,"sqlite.db").getAbsolutePath(),null,SQLiteDatabase.OPEN_READWRITE)){db.execSQL("DELETE FROM chat_messages WHERE send_time<?",new Object[]{firstNextDay});}
            SAFSource.Result history=SAFSource.refresh(isolated,treeB,true);activate(isolated,history);
            check(history.resetRequired && state.frame(fullDuration).day==0,"changed historical start resets the timeline");
            state.advance();write(database(isolated),new byte[128]);SAFSource.Result repaired=SAFSource.refresh(isolated,treeB,false);activate(isolated,repaired);
            check(repaired.changed && repaired.resetRequired && state.frame(fullDuration).day==0 && SAFSource.hasCurrentNormalizer(database(isolated)),"invalid private canonical cache rebuilds from the valid source");
            String repairedHash=hash(database(isolated));File previous=new File(database(isolated).getParentFile(),"replay.db.previous");check(database(isolated).renameTo(previous),"owned cache simulates the interrupted rename boundary");
            try(ReplayData data=new ReplayData(isolated)){check(repairedHash.equals(hash(database(isolated))) && !previous.exists(),"missing current database recovers its exact previous file");}
            isolated.getSharedPreferences("offline_source",0).edit().putString("source_tree",treeA.toString()).putString("source_hash","stale").commit();
            try(ReplayData data=new ReplayData(isolated)){check(treeB.equals(SAFSource.selected(isolated)) && !isolated.getSharedPreferences("offline_source",0).contains("source_hash"),"canonical identity repairs stale source preferences after activation");}
            check(sourceHash.equals(copySource(app,originalTree,"sqlite.db",null)),"original source database SHA-256 is unchanged");
            check(originalCanonical.equals(hash(current)),"application's active canonical database is unchanged");
            for(String name:saved.keySet())check(saved.get(name).equals(app.getSharedPreferences(name,0).getAll()),"application's active source and playback preferences are unchanged");
            return "Replay source access: "+checks+" checks passed; real archive messages="+fullCount+"; provider-backed append, rollback, source switch, media and cache recovery; active archive/preferences unchanged";
        } finally {
            ReplayAlarm.importing=previousImport;ReplayAlarm.reschedule(app);ReplaySourceTestProvider.unregister(token);
            isolated.clearPreferences();deleteOwned(root,root);
        }
    }
    private void media(Context app,Context isolated,Uri originalTree,File directory,File root,ReplaySourceTestProvider.State provider) throws Exception {
        String path=null,firstHash=null,secondHash=null;File first=new File(root,"image-first.bin"),second=new File(root,"image-second.bin");
        try(SQLiteDatabase db=read(database(isolated));Cursor cursor=db.rawQuery("SELECT media_path FROM messages WHERE type=2 AND media_path<>'' GROUP BY media_path ORDER BY MIN(id) LIMIT 16",null)){
            while(cursor.moveToNext()){String candidate=cursor.getString(0);if(path==null){path=candidate;firstHash=copySource(app,originalTree,candidate,first);}else{secondHash=copySource(app,originalTree,candidate,second);if(!firstHash.equals(secondHash))break;}}
        }
        check(path!=null && secondHash!=null && !firstHash.equals(secondHash),"archive has two distinct real images for media invalidation");
        File fixture=new File(directory,path);check(fixture.getParentFile().mkdirs(),"original media folders are preserved in the owned fixture");copy(first,fixture);provider.mode(ReplaySourceTestProvider.Mode.NORMAL);
        File cached=SAFSource.media(isolated,path);check(hash(cached).equals(firstHash) && cached.getPath().endsWith("/"+path),"local media copy retains original path, filename, case and content");
        int opens=provider.opens.get();check(SAFSource.media(isolated,path).equals(cached) && provider.opens.get()==opens,"unchanged reliable media metadata reuses cached content");
        provider.mode(ReplaySourceTestProvider.Mode.UNKNOWN_METADATA);check(hash(SAFSource.media(isolated,path)).equals(firstHash),"media reads succeed with unknown size and modification time");
        copy(second,fixture);check(hash(SAFSource.media(isolated,path)).equals(secondHash),"unknown media metadata cannot make changed content permanently stale");
        File missing=new File(root,"image-held.bin");check(fixture.renameTo(missing),"only the owned media fixture is hidden");String mediaPath=path;
        rejected(() -> SAFSource.media(isolated,mediaPath),"missing media is reported even when old cache bytes exist");check(missing.renameTo(fixture),"owned media fixture is restored");
        write(fixture,new byte[128]);File corrupt=SAFSource.media(isolated,path);rejected(() -> ReplayGalleryActivity.image(corrupt,128),"corrupt local image is rejected by the real decoder");
        copy(first,fixture);android.graphics.Bitmap image=ReplayGalleryActivity.image(SAFSource.media(isolated,path),128);check(image.getWidth()>0 && image.getHeight()>0,"valid media retry decodes after missing/corrupt data");image.recycle();provider.mode(ReplaySourceTestProvider.Mode.NORMAL);
    }
    private void unchanged(Context context,String canonical,Map<String,?> source,Map<String,?> clock,long count) throws Exception {
        check(canonical.equals(hash(database(context))),"failed update preserves exact canonical bytes");
        check(source.equals(context.getSharedPreferences("offline_source",0).getAll()) && clock.equals(context.getSharedPreferences("offline_replay",0).getAll()),"failed update preserves source identity and playback preferences");
        try(ReplayData data=new ReplayData(context)){check(count(context)==count,"old archive remains readable after a failed update");}
        File[] files=database(context).getParentFile().listFiles();for(File file:files)check(!file.getName().startsWith("source-") && !file.getName().startsWith("normalized-"),"failed update leaves no partial staging database");
    }
    private void activate(Context context,SAFSource.Result result) throws Exception {try(ReplayData data=new ReplayData(context)){ReplayState state=new ReplayState(context);boolean reset=state.ensureData(data.version,data.duration,data.epoch);if(result.resetRequired && !reset)state.reset();}}
    private Uri tree(Context app,String token,String name){return DocumentsContract.buildTreeDocumentUri(app.getPackageName()+".test_archive",token+":"+name);}
    private static File database(Context context){return new File(context.getFilesDir(),"replay/replay.db");}
    private static SQLiteDatabase read(File file){return SQLiteDatabase.openDatabase(file.getAbsolutePath(),null,SQLiteDatabase.OPEN_READONLY);}
    private static long scalar(SQLiteDatabase db,String sql){try(Cursor cursor=db.rawQuery(sql,null)){if(!cursor.moveToFirst())throw new AssertionError("Missing aggregate");return cursor.getLong(0);}}
    private static String value(SQLiteDatabase db,String sql){try(Cursor cursor=db.rawQuery(sql,null)){if(!cursor.moveToFirst())throw new AssertionError("Missing metadata");return cursor.getString(0);}}
    private static long count(Context context){try(SQLiteDatabase db=read(database(context))){return scalar(db,"SELECT COUNT(*) FROM messages");}}
    private static String copySource(Context context,Uri tree,String path,File target) throws Exception {SAFSource.Entry entry=SAFSource.find(context,tree,path);try(InputStream input=context.getContentResolver().openInputStream(entry.uri)){if(input==null)throw new IOException("Source stream unavailable");return transfer(input,target);}}
    private static void copy(File source,File target) throws Exception {try(InputStream input=new FileInputStream(source)){transfer(input,target);}}
    private static String hash(File file) throws Exception {try(InputStream input=new FileInputStream(file)){return transfer(input,null);}}
    private static String transfer(InputStream input,File target) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");try(OutputStream output=target==null?null:new FileOutputStream(target)){byte[] buffer=new byte[65536];int n;while((n=input.read(buffer))!=-1){digest.update(buffer,0,n);if(output!=null)output.write(buffer,0,n);}if(output!=null)((FileOutputStream)output).getFD().sync();}
        StringBuilder result=new StringBuilder();for(byte b:digest.digest())result.append(String.format(java.util.Locale.ROOT,"%02x",b&255));return result.toString();
    }
    private static void write(File target,byte[] bytes) throws Exception {try(FileOutputStream output=new FileOutputStream(target)){output.write(bytes);output.getFD().sync();}}
    private static void deleteOwned(File root,File file) throws Exception {String base=root.getCanonicalPath(),path=file.getCanonicalPath();if(!path.equals(base) && !path.startsWith(base+File.separator))throw new AssertionError("Test cleanup escaped its owned directory");if(file.isDirectory()){File[] children=file.listFiles();if(children!=null)for(File child:children)deleteOwned(root,child);}if(file.exists() && !file.delete())throw new IOException("Cannot remove owned fixture");}
    private void rejected(Checked operation,String message) throws Exception {boolean failed=false;try{operation.run();}catch(IOException expected){failed=true;}check(failed,message);}
    private void check(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
}
