package local.replive.replay;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** 仅调试使用的受保护只读提供器，不向文件选择器暴露私人测试根目录。 */
public final class ReplaySourceTestProvider extends DocumentsProvider {
    enum Mode { NORMAL, UNKNOWN_METADATA, DENIED, CHANGING }
    static final class State {
        volatile Mode mode=Mode.NORMAL;
        final AtomicInteger opens=new AtomicInteger(),databaseOpens=new AtomicInteger();
        void mode(Mode value){mode=value;opens.set(0);databaseOpens.set(0);}
    }
    private static final ConcurrentHashMap<String,State> STATES=new ConcurrentHashMap<>();
    private static final String[] DOCUMENT_COLUMNS={DocumentsContract.Document.COLUMN_DOCUMENT_ID,DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_LAST_MODIFIED,DocumentsContract.Document.COLUMN_FLAGS};
    static State register(String token){if(!token.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Test token");State state=new State();if(STATES.putIfAbsent(token,state)!=null)throw new IllegalArgumentException("Duplicate test token");return state;}
    static void unregister(String token){STATES.remove(token);}
    static File root(Context context,String token){if(!token.matches("[0-9a-f]{32}"))throw new IllegalArgumentException("Test token");return new File(context.getCacheDir(),"source-provider-"+token);}
    @Override public boolean onCreate(){return true;}
    @Override public Cursor queryRoots(String[] projection){return new MatrixCursor(projection==null?new String[]{DocumentsContract.Root.COLUMN_ROOT_ID,DocumentsContract.Root.COLUMN_DOCUMENT_ID,DocumentsContract.Root.COLUMN_TITLE,DocumentsContract.Root.COLUMN_FLAGS}:projection);}
    private State state(String id) throws FileNotFoundException {
        if(!id.matches("[0-9a-f]{32}:[ab](/.*)?"))throw new FileNotFoundException("Unrecognized test document");
        State state=STATES.get(id.substring(0,32));if(state==null)throw new FileNotFoundException("Test has ended");
        if(state.mode==Mode.DENIED)throw new SecurityException("Test provider access denied");return state;
    }
    private File file(String id) throws FileNotFoundException {
        state(id);
        try{File root=root(getContext(),id.substring(0,32)).getCanonicalFile(),file=new File(root,id.substring(33)).getCanonicalFile();
            if(!file.getPath().startsWith(root.getPath()+File.separator) || !file.exists())throw new FileNotFoundException("Missing test document");return file;
        }catch(IOException error){throw new FileNotFoundException(error.getMessage());}
    }
    private void add(MatrixCursor cursor,String id,File file) throws FileNotFoundException {
        State state=state(id);boolean unknown=state.mode==Mode.UNKNOWN_METADATA || state.mode==Mode.CHANGING;
        MatrixCursor.RowBuilder row=cursor.newRow();for(String column:cursor.getColumnNames()) {
            Object value=null;
            if(DocumentsContract.Document.COLUMN_DOCUMENT_ID.equals(column))value=id;
            else if(DocumentsContract.Document.COLUMN_DISPLAY_NAME.equals(column))value=file.getName();
            else if(DocumentsContract.Document.COLUMN_MIME_TYPE.equals(column))value=file.isDirectory()?DocumentsContract.Document.MIME_TYPE_DIR:"application/octet-stream";
            else if(DocumentsContract.Document.COLUMN_SIZE.equals(column) && !unknown)value=file.length();
            else if(DocumentsContract.Document.COLUMN_LAST_MODIFIED.equals(column) && !unknown)value=file.lastModified();
            else if(DocumentsContract.Document.COLUMN_FLAGS.equals(column))value=0;
            row.add(value);
        }
    }
    @Override public Cursor queryDocument(String id,String[] projection) throws FileNotFoundException {MatrixCursor cursor=new MatrixCursor(projection==null?DOCUMENT_COLUMNS:projection);add(cursor,id,file(id));return cursor;}
    @Override public Cursor queryChildDocuments(String parent,String[] projection,String sortOrder) throws FileNotFoundException {
        File directory=file(parent);File[] children=directory.listFiles();if(children==null)throw new FileNotFoundException("Not a test directory");
        MatrixCursor cursor=new MatrixCursor(projection==null?DOCUMENT_COLUMNS:projection);
        for(File child:children)add(cursor,parent+"/"+child.getName(),child);return cursor;
    }
    @Override public boolean isChildDocument(String parent,String child){try{return file(child).getPath().startsWith(file(parent).getPath()+File.separator);}catch(FileNotFoundException error){return false;}}
    @Override public ParcelFileDescriptor openDocument(String id,String mode,CancellationSignal signal) throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("Test provider is read-only");if(signal!=null)signal.throwIfCanceled();
        State state=state(id);File source=file(id);state.opens.incrementAndGet();
        if("sqlite.db".equals(source.getName()) && state.databaseOpens.getAndIncrement()%2==1 && state.mode==Mode.CHANGING)source=new File(source.getParentFile(),"changing-copy.db");
        return ParcelFileDescriptor.open(source,ParcelFileDescriptor.MODE_READ_ONLY);
    }
}
