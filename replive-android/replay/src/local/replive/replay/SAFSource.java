package local.replive.replay;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

final class SAFSource {
    static final class Entry {
        Uri uri; String name, mime; long size, modified;
    }
    static final class Result {
        boolean changed, resetRequired; String message;
    }
    static Uri selected(Context context) {
        String uri = preferences(context).getString("source_tree", "");
        return uri.isEmpty() ? null : Uri.parse(uri);
    }
    private static SharedPreferences preferences(Context c) { return c.getSharedPreferences("offline_source", Context.MODE_PRIVATE); }
    static List<Entry> children(Context context, Uri tree, Uri directory) throws IOException {
        List<Entry> result = new ArrayList<>();
        Uri query = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(directory));
        try (Cursor c = context.getContentResolver().query(query, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED}, null, null, null)) {
            if (c == null) throw new IOException("无法读取数据目录");
            while (c.moveToNext()) {
                Entry e = new Entry(); e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)); e.name = c.getString(1); e.mime = c.getString(2);
                e.size = c.isNull(3) ? -1 : c.getLong(3); e.modified = c.isNull(4) ? 0 : c.getLong(4); result.add(e);
            }
        } catch (RuntimeException e) { throw new IOException("数据目录访问权限失效，请重新选择目录", e); }
        return result;
    }
    static Entry find(Context c, Uri tree, String path) throws IOException {
        Uri directory = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Entry found = null;
        for (String part : path.split("/")) {
            if (part.isEmpty() || part.equals(".") || part.equals("..") || part.indexOf('\\') >= 0) throw new IOException("无效的媒体相对路径");
            found = null;
            for (Entry entry : children(c, tree, directory)) if (part.equals(entry.name)) { found = entry; break; }
            if (found == null) throw new FileNotFoundException("目录中未找到 " + path);
            directory = found.uri;
        }
        return found;
    }
    static synchronized File media(Context context, String path) throws IOException {
        ReplayData.requireMediaPath(path);
        Uri tree = selected(context); if (tree == null) throw new IOException("尚未选择数据目录");
        Entry entry;
        try { entry = find(context, tree, path); }
        catch (IOException e) {
            if (!path.startsWith("media/profile/")) throw e;
            int split = path.lastIndexOf('/'); Entry directory = find(context, tree, path.substring(0, split));
            entry = findRecursive(context, tree, directory.uri, path.substring(split + 1), 0);
            if (entry == null) entry = newestAvatar(context, tree, directory.uri, 0);
            if (entry == null) throw e;
        }
        String treeKey = Integer.toHexString(tree.toString().hashCode());
        File cached = new File(context.getCacheDir(), "source-media/" + treeKey + "/" + path);
        File marker = new File(cached.getParentFile(), cached.getName() + ".source-meta");
        String metadata = entry.uri + "|" + entry.size + "|" + entry.modified;
        if (entry.size >= 0 && entry.modified > 0 && cached.isFile() && cached.length() == entry.size && marker.isFile() && marker.length() < 65536) {
            try (InputStream input = new FileInputStream(marker)) { byte[] bytes = new byte[(int) marker.length()]; int n = input.read(bytes); if (n == bytes.length && metadata.equals(new String(bytes, "UTF-8"))) { cached.setLastModified(System.currentTimeMillis()); return cached; } }
        }
        if (!cached.getParentFile().isDirectory() && !cached.getParentFile().mkdirs()) throw new IOException("无法创建本地媒体缓存");
        File temporary = new File(cached.getParentFile(), cached.getName() + ".source-new");
        try { copy(context, entry, temporary); if (!temporary.renameTo(cached)) throw new IOException("无法启用媒体缓存");
            try (FileOutputStream output = new FileOutputStream(marker)) { output.write(metadata.getBytes("UTF-8")); }
        } finally { if (temporary.exists()) temporary.delete(); }
        trimCache(new File(context.getCacheDir(), "source-media"), cached);
        return cached;
    }
    static synchronized void invalidateMedia(Context context, String path) throws IOException {
        ReplayData.requireMediaPath(path);
        Uri tree = selected(context); if (tree == null) throw new IOException("尚未选择数据目录");
        File cached = new File(context.getCacheDir(), "source-media/" + Integer.toHexString(tree.toString().hashCode()) + "/" + path);
        File marker = new File(cached.getParentFile(), cached.getName() + ".source-meta");
        if (marker.exists() && !marker.delete()) throw new IOException("无法重置媒体缓存");
    }
    private static Entry newestAvatar(Context context, Uri tree, Uri directory, int depth) throws IOException {
        if (depth > 8) return null;
        Entry newest = null;
        for (Entry e : children(context, tree, directory)) {
            Entry candidate = null;
            if (DocumentsContract.Document.MIME_TYPE_DIR.equals(e.mime)) candidate = newestAvatar(context, tree, e.uri, depth + 1);
            else if (e.name.contains("following_oshi_user_profile") || e.name.contains("sm_profile")) candidate = e;
            if (candidate != null && (newest == null || candidate.modified > newest.modified || (candidate.modified == newest.modified && candidate.name.compareTo(newest.name) > 0))) newest = candidate;
        }
        return newest;
    }
    private static void collectCache(File directory, List<File> files) {
        File[] children = directory.listFiles(); if (children == null) return;
        for (File f : children) { if (f.isDirectory()) collectCache(f, files); else if (!f.getName().endsWith(".source-meta") && !f.getName().endsWith(".source-new")) files.add(f); }
    }
    private static void trimCache(File root, File protectedFile) {
        List<File> files = new ArrayList<>(); collectCache(root, files); long total = 0;
        for (File f : files) total += f.length();
        files.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (File f : files) {
            if (total <= 512L * 1024 * 1024) break;
            if (f.equals(protectedFile)) continue;
            long size = f.length(); if (f.delete()) { total -= size; new File(f.getParentFile(), f.getName() + ".source-meta").delete(); }
        }
    }
    private static Entry findRecursive(Context context, Uri tree, Uri directory, String name, int depth) throws IOException {
        if (depth > 8) return null;
        List<Entry> entries = children(context, tree, directory);
        for (Entry e : entries) if (name.equals(e.name) && !DocumentsContract.Document.MIME_TYPE_DIR.equals(e.mime)) return e;
        for (Entry e : entries) if (DocumentsContract.Document.MIME_TYPE_DIR.equals(e.mime)) { Entry found = findRecursive(context, tree, e.uri, name, depth + 1); if (found != null) return found; }
        return null;
    }
    private static String copy(Context c, Entry entry, File target) throws IOException {
        try { MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = c.getContentResolver().openInputStream(entry.uri); FileOutputStream output = target == null ? null : new FileOutputStream(target)) {
                if (input == null) throw new IOException("无法读取源文件");
                byte[] buffer = new byte[65536]; long total = 0; int n;
                while ((n = input.read(buffer)) != -1) { checkCancelled(); total += n; if (total > 8L * 1024 * 1024 * 1024) throw new IOException("源文件超过8GiB限制"); digest.update(buffer, 0, n); if (output != null) output.write(buffer, 0, n); }
                if (entry.size >= 0 && total != entry.size) throw new IOException("读取期间源文件长度发生变化");
                if (output != null) output.getFD().sync();
            }
            StringBuilder hash = new StringBuilder(); for (byte b : digest.digest()) hash.append(String.format(java.util.Locale.ROOT, "%02x", b & 255)); return hash.toString();
        } catch (IOException e) { throw e; } catch (Exception e) { throw new IOException("无法读取源文件", e); }
    }
    private static void requireSettled(Context c, Uri tree) throws IOException {
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        for (Entry e : children(c, tree, root)) if ((e.name.equals("sqlite.db-wal") || e.name.equals("sqlite.db-journal")) && e.size != 0) {
            throw new IOException("源数据库存在未合并的 WAL/事务日志。请先关闭同步程序并完成 SQLite checkpoint，再更新离线数据。");
        }
    }
    static synchronized Result refresh(Context context, Uri tree, boolean force) throws IOException {
        checkCancelled();
        Result result = new Result(); File directory = new File(context.getFilesDir(), "replay");
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("无法创建重放数据目录");
        File current = new File(directory, "replay.db"); SharedPreferences prefs = preferences(context);
        File backup = new File(directory, "replay.db.previous");
        if (!current.isFile() && backup.isFile() && !backup.renameTo(current)) throw new IOException("无法恢复重放数据库备份");
        Entry source = find(context, tree, "sqlite.db");
        boolean sameTree = tree.toString().equals(prefs.getString("source_tree", ""));
        force = force || !hasCurrentNormalizer(current);
        requireSettled(context, tree);
        if (!force && sameTree && current.isFile() && source.modified > 0 && source.size >= 0
                && source.modified == prefs.getLong("source_modified", -1) && source.size == prefs.getLong("source_size", -2)) return result;
        File sourceCopy = new File(directory, "source-" + System.nanoTime() + ".db");
        File stage = new File(directory, "normalized-" + System.nanoTime() + ".db");
        try {
            String hash = copy(context, source, sourceCopy);
            if (!hash.equals(copy(context, find(context, tree, "sqlite.db"), null))) throw new IOException("源数据库仍在变化，请暂停同步后重试");
            requireSettled(context, tree);
            if (!force && sameTree && current.isFile() && hash.equals(prefs.getString("source_hash", ""))) {
                prefs.edit().putLong("source_modified", source.modified).putLong("source_size", source.size).commit(); return result;
            }
            String previousStart = null; boolean invalidPrevious = false;
            if (current.isFile()) { try { previousStart = metadata(current, "source_start"); } catch (Exception e) { invalidPrevious = true; } }
            SourceSnapshot.convert(sourceCopy, stage, previousStart);
            checkCancelled();
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(stage.getAbsolutePath(), null, SQLiteDatabase.OPEN_READWRITE)) {
                db.execSQL("INSERT OR REPLACE INTO meta(key,value) VALUES('source_tree_uri',?)", new Object[]{tree.toString()});
            }
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(stage.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY); Cursor check = db.rawQuery("PRAGMA quick_check", null)) {
                if (!check.moveToFirst() || !"ok".equals(check.getString(0))) throw new IOException("规范化数据完整性校验失败");
            }
            String nextStart = metadata(stage, "source_start");
            result.resetRequired = invalidPrevious || (previousStart != null && (!previousStart.equals(nextStart) || !sameTree));
            checkCancelled();
            if (backup.exists() && !backup.delete()) throw new IOException("无法清理上次数据库备份");
            if (current.exists() && !current.renameTo(backup)) throw new IOException("无法保留当前数据库");
            if (!stage.renameTo(current)) { if (backup.exists()) backup.renameTo(current); throw new IOException("无法启用规范化数据库"); }
            prefs.edit().putString("source_tree", tree.toString()).putString("source_hash", hash).putLong("source_modified", source.modified).putLong("source_size", source.size).commit();
            if (backup.exists()) backup.delete(); result.changed = true;
            result.message = result.resetRequired ? "源目录或历史起点已变化，已回到 day1" : "数据已更新，重放进度已保留";
            return result;
        } finally {
            sourceCopy.delete(); stage.delete(); new File(sourceCopy + "-journal").delete(); new File(stage + "-journal").delete();
        }
    }
    static boolean hasCurrentNormalizer(File file) {
        if (!file.isFile()) return false;
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(file.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor c = db.rawQuery("SELECT key,value FROM meta WHERE key IN ('normalizer_version','sender_policy')", null)) {
            String version = null, policy = null;
            while (c.moveToNext()) {
                if ("normalizer_version".equals(c.getString(0))) version = c.getString(1);
                else if ("sender_policy".equals(c.getString(0))) policy = c.getString(1);
            }
            return SourceSnapshot.NORMALIZER_VERSION.equals(version) && SourceSnapshot.SENDER_POLICY.equals(policy);
        } catch (Exception e) { return false; }
    }
    private static void checkCancelled() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("数据读取已取消");
    }
    static void recoverSelection(Context context, String tree) {
        if (tree != null && !tree.isEmpty() && !tree.equals(preferences(context).getString("source_tree", "")))
            preferences(context).edit().putString("source_tree", tree).remove("source_hash").remove("source_modified").remove("source_size").commit();
    }
    private static String metadata(File dbFile, String key) throws IOException {
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY);
             Cursor c = db.rawQuery("SELECT value FROM meta WHERE key=?", new String[]{key})) {
            if (!c.moveToFirst()) throw new IOException("缺少重放元数据 " + key); return c.getString(0);
        }
    }
}
