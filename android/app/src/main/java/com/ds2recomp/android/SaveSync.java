package com.ds2recomp.android;

import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract.Document;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Save sync folder (CTRL -> Save backups -> Sync folder; off until the player picks a folder). The owner, 2026-11-27:
 * "i would like to implement syncthing to share saves between devices ... I should think actual game save to avoid
 * duplicates and having to restore. anything we should build in the app to make it easier?"
 *
 * The game's save lives in Android/data, which no other app can reach since Android 11 (Syncthing included), so the
 * app keeps one copy of it in a folder the player picks with the system folder picker and shares with Syncthing (or
 * any sync app): "DS2 save sync/<xuid>/465307E4/..." plus "DS2 sync.txt", written last, naming the copy (a random id),
 * the device, the save's time and every file's size and MD5.
 *
 * Out: the backup thread (SaveBackups.Worker) copies the save there once it has changed and stayed still for 10 s,
 * also when the game goes to the background, and CTRL's Exit does one last copy. Files are overwritten in place (no
 * new folders: nothing piles up for the sync app); a copy the game saved into is not marked, and the marker's
 * checksums keep a half-written or half-synced copy from ever being loaded.
 *
 * In: at the start, before the game reads its save (RuntimeActivity.onCreate, after a restore), a copy from another
 * device that this device has not taken yet is taken by itself only when this device has no save. Otherwise the game
 * starts on this device's save and asks which one to keep, the two side by side: soul level, soul memory and souls
 * (noted from the running game every minute and carried in the marker; the owner, 2026-11-29: "just want to make sure
 * it's dont automatically override a newer save"), and when each was saved. The one behind (less soul memory, or
 * without it an older save) is marked, and choosing it asks once more. The replaced save goes to user_before_restore/
 * as with a restore. A copy whose files don't match its marker yet (still syncing) waits for the next start.
 */
final class SaveSync {
    private static final String TAG = "ds2recomp";
    private static final String PREFERENCES = "save_sync";
    private static final String FOLDER = "folder";
    private static final String DEVICE_ID = "device_id";
    /** The id of the copy both sides last agreed on (sent or taken). */
    private static final String LAST_ID = "last_id";
    /** This device's save signature (SaveBackups.signature) at that moment. */
    private static final String LOCAL_SIGNATURE = "local_signature";
    private static final String LAST_TIME = "last_time";
    private static final String LAST_WHAT = "last_what";
    /** A copy prepared to be taken at the next start (the player chose it): its id. */
    private static final String PENDING_ID = "pending_id";
    /** That copy's progress (Summary text), this device's once it is taken. */
    private static final String PENDING_SUMMARY = "pending_summary";
    /** This device's save's progress (Summary text), noted from the running game. */
    private static final String LOCAL_SUMMARY = "local_summary";

    static final String SYNC_DIR = "DS2 save sync";
    static final String MARKER = "DS2 sync.txt";
    private static final Pattern LINE = Pattern.compile("(?m)^(id|device|device_name|saved|summary)=(.*)$");
    private static final Pattern FILE_LINE = Pattern.compile("(?m)^file=(\\d+) ([0-9a-f]{32}) (.+)$");

    private SaveSync() {}

    // Setting ----------------------------------------------------------------------------------------------------

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    static Uri folderSetting(Context context) {
        String value = prefs(context).getString(FOLDER, null);
        return value == null || value.isEmpty() ? null : Uri.parse(value);
    }

    /** The sync folder, or null when sync is off or the folder can no longer be opened. */
    static Uri folder(Context context) {
        Uri tree = folderSetting(context);
        return tree != null && SaveBackups.hasAccess(context, tree) ? tree : null;
    }

    /** Sets the folder (null: off); a new folder starts without a common copy (the first sync asks when both have one). */
    static void setFolder(Context context, Uri tree) {
        ContentResolver resolver = context.getContentResolver();
        Uri previous = folderSetting(context);
        Uri backups = SaveBackups.folderSetting(context);
        int access = Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
        if (tree != null) resolver.takePersistableUriPermission(tree, access);
        if (previous != null && !previous.equals(tree) && !previous.equals(backups)) {
            try {
                resolver.releasePersistableUriPermission(previous, access);
            } catch (SecurityException ignored) {
                // Already gone.
            }
        }
        prefs(context).edit().putString(FOLDER, tree != null ? tree.toString() : null).remove(LAST_ID)
            .remove(LOCAL_SIGNATURE).remove(PENDING_ID).commit();
        Log.i(TAG, "save sync: " + (tree != null ? "folder " + tree : "off"));
    }

    private static String deviceId(Context context) {
        SharedPreferences prefs = prefs(context);
        String id = prefs.getString(DEVICE_ID, null);
        if (id == null) {
            id = UUID.randomUUID().toString();
            prefs.edit().putString(DEVICE_ID, id).apply();
        }
        return id;
    }

    /** The device's own name ("Galaxy S25"), else its model. */
    static String deviceName(Context context) {
        String name = null;
        try {
            name = Settings.Global.getString(context.getContentResolver(), "device_name");
        } catch (RuntimeException ignored) {
            // The model below.
        }
        if (name == null || name.trim().isEmpty()) name = Build.MODEL;
        return name.replace('\n', ' ').trim();
    }

    /** "Last sync: 26 Nov 21:14, sent" for the page, or null. */
    static String lastSync(Context context) {
        SharedPreferences prefs = prefs(context);
        long time = prefs.getLong(LAST_TIME, 0);
        String what = prefs.getString(LAST_WHAT, null);
        return time == 0 || what == null ? null : context.getString(R.string.sync_last, SaveBackups.label(time), what);
    }

    // Progress -------------------------------------------------------------------------------------------------

    /** A save's progress: soul level, soul memory, souls ("sl=52;sm=126161;souls=0"); -1 where not known. */
    static final class Summary {
        final int level;
        final long soulMemory, souls;

        private Summary(int level, long soulMemory, long souls) {
            this.level = level;
            this.soulMemory = soulMemory;
            this.souls = souls;
        }

        static Summary parse(String text) {
            int level = -1;
            long memory = -1, souls = -1;
            if (text != null) {
                for (String part : text.split(";")) {
                    int eq = part.indexOf('=');
                    if (eq <= 0) continue;
                    try {
                        long value = Long.parseLong(part.substring(eq + 1).trim());
                        switch (part.substring(0, eq).trim()) {
                            case "sl": level = (int) value; break;
                            case "sm": memory = value; break;
                            case "souls": souls = value; break;
                            default: break;
                        }
                    } catch (NumberFormatException ignored) {
                        // Unknown.
                    }
                }
            }
            return new Summary(level, memory, souls);
        }

        boolean known() { return level > 0 && soulMemory >= 0; }

        String describe(Context context) {
            if (!known()) return context.getString(R.string.sync_progress_unknown);
            return context.getString(R.string.sync_progress, level,
                String.format(Locale.getDefault(), "%,d", soulMemory));
        }
    }

    /** Notes the running game's progress for this device's save (the backup thread, every minute; export). */
    static void noteLocalSummary(Context context) {
        String text;
        try {
            text = RuntimeActivity.nativeSaveSummary();
        } catch (Throwable e) {  // the game's library not loaded yet
            return;
        }
        if (text == null || !Summary.parse(text).known()) return;
        SharedPreferences prefs = prefs(context);
        if (!text.equals(prefs.getString(LOCAL_SUMMARY, ""))) prefs.edit().putString(LOCAL_SUMMARY, text).apply();
    }

    // The copy's marker ------------------------------------------------------------------------------------------

    static final class Marker {
        final String id, device, deviceName, text;
        final long saved;
        /** The copy's progress (Summary text), "" from an older version. */
        final String summary;
        /** Path from the sync folder ("<xuid>/465307E4/...") -> {size, md5}. */
        final Map<String, String[]> files = new LinkedHashMap<>();

        private Marker(String text) {
            this.text = text;
            Map<String, String> values = new java.util.HashMap<>();
            Matcher matcher = LINE.matcher(text);
            while (matcher.find()) values.put(matcher.group(1), matcher.group(2).trim());
            id = values.get("id");
            device = values.get("device");
            deviceName = values.containsKey("device_name") ? values.get("device_name") : "?";
            summary = values.containsKey("summary") ? values.get("summary") : "";
            long time = 0;
            try {
                time = Long.parseLong(values.containsKey("saved") ? values.get("saved") : "0");
            } catch (NumberFormatException ignored) {
                // Unknown.
            }
            saved = time;
            Matcher file = FILE_LINE.matcher(text);
            while (file.find()) files.put(file.group(3), new String[] {file.group(1), file.group(2)});
        }

        static Marker parse(String text) {
            if (text == null) return null;
            Marker marker = new Marker(text);
            return marker.id == null || marker.device == null || marker.files.isEmpty() ? null : marker;
        }

        String when() { return saved > 0 ? SaveBackups.label(saved) : "?"; }
    }

    /** The copy in the sync folder now, or null (none, unreadable). */
    static Marker readRemote(Context context) {
        Uri tree = folder(context);
        if (tree == null) return null;
        try {
            ContentResolver resolver = context.getContentResolver();
            Uri dir = child(resolver, tree, SaveBackups.rootDocument(tree), SYNC_DIR, true);
            Uri marker = dir == null ? null : child(resolver, tree, dir, MARKER, false);
            return marker == null ? null : Marker.parse(SaveBackups.readMarker(resolver, marker));
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "save sync: cannot read the sync folder: " + e);
            return null;
        }
    }

    // Folder helpers ---------------------------------------------------------------------------------------------

    private static Uri child(ContentResolver resolver, Uri tree, Uri parent, String name, boolean folder)
            throws IOException {
        for (SaveBackups.Entry entry : SaveBackups.children(resolver, tree, parent)) {
            if (entry.name.equals(name) && entry.folder == folder) return entry.uri;
        }
        return null;
    }

    private static Uri folderFor(ContentResolver resolver, Uri tree, Uri parent, String name) throws IOException {
        Uri found = child(resolver, tree, parent, name, true);
        return found != null ? found : SaveBackups.create(resolver, parent, Document.MIME_TYPE_DIR, name);
    }

    /** Names a sync app leaves next to the files (temporary and conflict copies): never read, never deleted. */
    private static boolean syncAppFile(String name) {
        return name.startsWith(".") || name.startsWith("~syncthing~") || name.contains(".sync-conflict-");
    }

    private static MessageDigest md5() {
        try {
            return MessageDigest.getInstance("MD5");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder();
        for (byte b : bytes) text.append(String.format(Locale.ROOT, "%02x", b & 0xff));
        return text.toString();
    }

    // Out --------------------------------------------------------------------------------------------------------

    /** The sync folder holds a copy from another device that this one has not taken: nothing was written. */
    static final class Conflict extends IOException {
        final Marker remote;

        Conflict(Marker remote) {
            super("the sync folder has a newer save from " + remote.deviceName);
            this.remote = remote;
        }
    }

    /** Whether this device's save changed since the last sync. */
    static boolean localChanged(Context context) {
        String signature = SaveBackups.signature(SaveBackups.userRoot(context));
        return !signature.isEmpty()
            && !SaveBackups.sameSignature(signature, prefs(context).getString(LOCAL_SIGNATURE, ""));
    }

    /**
     * Copies this device's save into the sync folder when it changed since the last sync (always with force), unless
     * the folder holds a copy from another device this one has not taken (Conflict; overwrite: write anyway, the
     * player chose this save). Returns false when there was nothing to send.
     */
    static boolean export(Context context, boolean force, boolean overwrite) throws IOException {
        synchronized (SaveBackups.COPY_LOCK) {
            Uri tree = folder(context);
            if (tree == null) return false;
            File user = SaveBackups.userRoot(context);
            String before = SaveBackups.signature(user);
            List<File> saves = SaveBackups.saveFolders(user);
            if (saves.isEmpty()) return false;
            SharedPreferences prefs = prefs(context);
            if (!force && SaveBackups.sameSignature(before, prefs.getString(LOCAL_SIGNATURE, ""))) return false;
            noteLocalSummary(context);
            String self = deviceId(context);
            Marker remote = readRemote(context);
            if (!overwrite && remote != null && !remote.id.equals(prefs.getString(LAST_ID, ""))
                    && !remote.device.equals(self)) {
                throw new Conflict(remote);
            }
            ContentResolver resolver = context.getContentResolver();
            Uri dir = folderFor(resolver, tree, SaveBackups.rootDocument(tree), SYNC_DIR);
            StringBuilder lines = new StringBuilder();
            StringBuilder times = new StringBuilder();
            Set<String> written = new HashSet<>();
            long[] totals = new long[3];  // files, bytes, newest file time
            byte[] buffer = new byte[1 << 16];
            for (File save : saves) {
                String profile = save.getParentFile().getName();
                Uri profileDir = folderFor(resolver, tree, dir, profile);
                String path = profile + "/" + SaveBackups.TITLE_ID;
                times.append("time=").append(save.lastModified()).append(' ').append(path).append('\n');
                writeTree(resolver, tree, save, folderFor(resolver, tree, profileDir, SaveBackups.TITLE_ID), true, path,
                    buffer, lines, times, written, totals);
                removeStale(resolver, tree, profileDir, profile, written);
            }
            if (!before.equals(SaveBackups.signature(user))) throw new SaveBackups.SaveChanged();
            String id = UUID.randomUUID().toString();
            String text = "Dark Souls II (Android port): the synced save. Share this folder with Syncthing (or any sync"
                + " app) between your devices; each one asks before it loads a save from another device.\n"
                + "id=" + id + "\ndevice=" + self + "\ndevice_name=" + deviceName(context)
                + "\nsaved=" + totals[2] + "\nsummary=" + prefs.getString(LOCAL_SUMMARY, "")
                + "\nfiles=" + totals[0] + "\nbytes=" + totals[1] + "\n" + lines + times;
            Uri marker = child(resolver, tree, dir, MARKER, false);
            if (marker == null) marker = SaveBackups.create(resolver, dir, "text/plain", MARKER);
            try (OutputStream output = resolver.openOutputStream(marker, "wt")) {
                if (output == null) throw new IOException("cannot write " + MARKER);
                output.write(text.getBytes(StandardCharsets.UTF_8));
            }
            long now = System.currentTimeMillis();
            prefs.edit().putString(LAST_ID, id).putString(LOCAL_SIGNATURE, before).putLong(LAST_TIME, now)
                .putString(LAST_WHAT, context.getString(R.string.sync_sent)).apply();
            Log.i(TAG, "save sync: sent " + totals[0] + " files, " + totals[1] + " bytes (copy " + id + ")");
            return true;
        }
    }

    private static void writeTree(ContentResolver resolver, Uri tree, File from, Uri to, boolean top, String path,
                                  byte[] buffer, StringBuilder lines, StringBuilder times, Set<String> written,
                                  long[] totals) throws IOException {
        File[] files = from.listFiles();
        if (files == null) throw new IOException("cannot read " + from);
        Arrays.sort(files);
        Map<String, SaveBackups.Entry> existing = new java.util.HashMap<>();
        for (SaveBackups.Entry entry : SaveBackups.children(resolver, tree, to)) existing.put(entry.name, entry);
        for (File file : files) {
            if (top && file.getName().equals(SaveBackups.MARKETPLACE)) continue;
            String relative = path + "/" + file.getName();
            SaveBackups.Entry entry = existing.get(file.getName());
            times.append("time=").append(file.lastModified()).append(' ').append(relative).append('\n');
            if (file.isDirectory()) {
                Uri sub = entry != null && entry.folder ? entry.uri
                    : SaveBackups.create(resolver, to, Document.MIME_TYPE_DIR, file.getName());
                writeTree(resolver, tree, file, sub, false, relative, buffer, lines, times, written, totals);
                continue;
            }
            if (!file.isFile()) continue;
            if (entry != null && entry.folder) SaveBackups.delete(resolver, tree, entry.uri);
            Uri target = entry != null && !entry.folder ? entry.uri
                : SaveBackups.create(resolver, to, "application/octet-stream", file.getName());
            MessageDigest digest = md5();
            long size = 0;
            try (InputStream input = new FileInputStream(file);
                 OutputStream output = resolver.openOutputStream(target, "wt")) {
                if (output == null) throw new IOException("cannot write " + file.getName());
                for (int n; (n = input.read(buffer)) > 0; ) {
                    output.write(buffer, 0, n);
                    digest.update(buffer, 0, n);
                    size += n;
                }
            }
            lines.append("file=").append(size).append(' ').append(hex(digest.digest())).append(' ').append(relative)
                .append('\n');
            written.add(relative);
            ++totals[0];
            totals[1] += size;
            totals[2] = Math.max(totals[2], file.lastModified());
        }
    }

    /** Deletes files in the profile's copy that the save no longer has (not the sync app's own files). */
    private static void removeStale(ContentResolver resolver, Uri tree, Uri folder, String path, Set<String> keep)
            throws IOException {
        for (SaveBackups.Entry entry : SaveBackups.children(resolver, tree, folder)) {
            if (syncAppFile(entry.name)) continue;
            String relative = path + "/" + entry.name;
            if (entry.folder) {
                removeStale(resolver, tree, entry.uri, relative, keep);
            } else if (!keep.contains(relative)) {
                SaveBackups.delete(resolver, tree, entry.uri);
                Log.i(TAG, "save sync: removed " + relative + " from the sync folder");
            }
        }
    }

    // In ---------------------------------------------------------------------------------------------------------

    /** The copy in the sync folder does not match its marker yet (a sync app still copying it). */
    static final class Incomplete extends IOException {
        Incomplete(String what) {
            super(what);
        }
    }

    /**
     * Copies the remote copy into save_restore_pending/ (checked against its marker), for applyPendingRestore at the
     * next start or right away (atStart). Throws Incomplete when it doesn't match its marker.
     */
    static void prepareTake(Context context, Marker remote) throws IOException {
        synchronized (SaveBackups.COPY_LOCK) {
            Uri tree = folder(context);
            if (tree == null) throw new IOException(context.getString(R.string.sync_no_folder));
            ContentResolver resolver = context.getContentResolver();
            File root = SaveBackups.appRoot(context);
            File staging = new File(root, SaveBackups.PENDING_STAGING);
            SaveBackups.deleteRecursively(staging);
            try {
                Uri dir = child(resolver, tree, SaveBackups.rootDocument(tree), SYNC_DIR, true);
                if (dir == null) throw new Incomplete("no " + SYNC_DIR + " folder");
                byte[] buffer = new byte[1 << 16];
                for (Map.Entry<String, String[]> file : remote.files.entrySet()) {
                    String[] parts = file.getKey().split("/");
                    Uri at = dir;
                    File target = staging;
                    for (int i = 0; i < parts.length; ++i) {
                        String name = parts[i];
                        if (name.isEmpty() || name.equals(".") || name.equals("..")) throw new IOException("bad path");
                        boolean last = i == parts.length - 1;
                        at = at == null ? null : child(resolver, tree, at, name, !last);
                        target = new File(target, name);
                    }
                    if (at == null) throw new Incomplete(file.getKey() + " missing");
                    //noinspection ResultOfMethodCallIgnored
                    target.getParentFile().mkdirs();
                    MessageDigest digest = md5();
                    long size = 0;
                    try (InputStream input = resolver.openInputStream(at);
                         OutputStream output = new FileOutputStream(target)) {
                        if (input == null) throw new IOException("cannot read " + file.getKey());
                        for (int n; (n = input.read(buffer)) > 0; ) {
                            output.write(buffer, 0, n);
                            digest.update(buffer, 0, n);
                            size += n;
                        }
                    }
                    if (size != Long.parseLong(file.getValue()[0]) || !hex(digest.digest()).equals(file.getValue()[1])) {
                        throw new Incomplete(file.getKey() + " differs from the marker");
                    }
                }
                if (SaveBackups.saveFolders(staging).isEmpty()) throw new Incomplete("no save in the copy");
                SaveBackups.writeText(new File(staging, SaveBackups.PENDING_NAME), "sync " + remote.deviceName);
                SaveBackups.writeText(new File(staging, SaveBackups.PENDING_TIMES), remote.text);
                File pending = new File(root, SaveBackups.PENDING);
                SaveBackups.deleteRecursively(pending);
                if (!staging.renameTo(pending)) throw new IOException("cannot move " + staging);
                prefs(context).edit().putString(PENDING_ID, remote.id + "|" + remote.deviceName)
                    .putString(PENDING_SUMMARY, remote.summary).commit();
                Log.i(TAG, "save sync: the save from " + remote.deviceName + " (copy " + remote.id
                    + ") waits for the start");
            } catch (IOException | RuntimeException e) {
                SaveBackups.deleteRecursively(staging);
                throw e;
            }
        }
    }

    /** What the start found: a message for the player, or a choice to ask (conflict). */
    static final class StartResult {
        final String message;
        final Marker conflict;

        StartResult(String message, Marker conflict) {
            this.message = message;
            this.conflict = conflict;
        }
    }

    /**
     * RuntimeActivity.onCreate, after SaveBackups.applyPendingRestore and before the game starts: notes a taken copy
     * (prepared earlier), or takes the sync folder's copy from another device when this device's save has not changed
     * since the last sync. Returns null when there is nothing to say.
     */
    static StartResult atStart(Context context) {
        SharedPreferences prefs = prefs(context);
        File user = SaveBackups.userRoot(context);
        String pendingId = prefs.getString(PENDING_ID, null);
        if (pendingId != null && !SaveBackups.hasPendingRestore(context)) {
            // A copy the player chose was put in place by applyPendingRestore just now.
            int bar = pendingId.indexOf('|');
            String id = bar > 0 ? pendingId.substring(0, bar) : pendingId;
            String name = bar > 0 ? pendingId.substring(bar + 1) : "?";
            prefs.edit().remove(PENDING_ID).putString(LAST_ID, id).putString(LOCAL_SIGNATURE, SaveBackups.signature(user))
                .putString(LOCAL_SUMMARY, prefs.getString(PENDING_SUMMARY, "")).remove(PENDING_SUMMARY)
                .putLong(LAST_TIME, System.currentTimeMillis())
                .putString(LAST_WHAT, context.getString(R.string.sync_received, name)).commit();
            return new StartResult(context.getString(R.string.sync_taken, name), null);
        }
        if (folder(context) == null) return null;
        Marker remote = readRemote(context);
        if (remote == null || remote.id.equals(prefs.getString(LAST_ID, "")) || remote.device.equals(deviceId(context))) {
            return null;
        }
        // This device has a save: never replaced without asking (the player compares the two).
        if (SaveBackups.hasSave(context)) {
            Log.i(TAG, "save sync: copy " + remote.id + " from " + remote.deviceName + " (" + remote.summary
                + ") vs this save (" + prefs.getString(LOCAL_SUMMARY, "") + (localChanged(context) ? ", changed" : "")
                + "): asking");
            return new StartResult(null, remote);
        }
        if (localChanged(context)) {
            String now = SaveBackups.signature(user);
            String then = prefs.getString(LOCAL_SIGNATURE, "");
            String first = "";
            String[] a = now.split("\n"), b = then.split("\n");
            for (int i = 0; i < Math.max(a.length, b.length); ++i) {
                String x = i < a.length ? a[i] : "-", y = i < b.length ? b[i] : "-";
                if (!x.equals(y)) {
                    first = "now '" + x + "' vs then '" + y + "'";
                    break;
                }
            }
            Log.i(TAG, "save sync: both changed (copy " + remote.id + " from " + remote.deviceName + "; this save: "
                + first + ")");
            return new StartResult(null, remote);
        }
        try {
            prepareTake(context, remote);
        } catch (Incomplete e) {
            Log.i(TAG, "save sync: the copy from " + remote.deviceName + " is not complete yet: " + e.getMessage());
            return new StartResult(context.getString(R.string.sync_incomplete, remote.deviceName), null);
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "save sync: could not take the copy from " + remote.deviceName + ": " + e);
            return new StartResult(context.getString(R.string.sync_failed, String.valueOf(e.getMessage())), null);
        }
        String applied = SaveBackups.applyPendingRestore(context);
        if (applied == null || SaveBackups.hasPendingRestore(context)) {
            return new StartResult(context.getString(R.string.sync_failed, "restore"), null);
        }
        prefs.edit().remove(PENDING_ID).putString(LAST_ID, remote.id).putString(LOCAL_SUMMARY, remote.summary)
            .putString(LOCAL_SIGNATURE, SaveBackups.signature(user)).putLong(LAST_TIME, System.currentTimeMillis())
            .putString(LAST_WHAT, context.getString(R.string.sync_received, remote.deviceName)).commit();
        Log.i(TAG, "save sync: took the save from " + remote.deviceName + " (copy " + remote.id + ")");
        return new StartResult(context.getString(R.string.sync_taken_when, remote.deviceName, remote.when()), null);
    }

    // Asking the player ------------------------------------------------------------------------------------------

    /** The newest save file's time on this device, for the conflict question. */
    private static long localSaved(Context context) {
        long newest = 0;
        for (File save : SaveBackups.saveFolders(SaveBackups.userRoot(context))) newest = Math.max(newest, newest(save));
        return newest;
    }

    private static long newest(File file) {
        if (file.isFile()) return file.lastModified();
        long result = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) result = Math.max(result, newest(child));
        return result;
    }

    /** Which of two saves is further along: >0 the other device's, <0 this device's, 0 not known or the same. */
    static int ahead(Summary mine, long mineSaved, Summary theirs, long theirsSaved) {
        if (mine.known() && theirs.known()) {
            if (theirs.soulMemory != mine.soulMemory) return Long.compare(theirs.soulMemory, mine.soulMemory);
            if (theirs.level != mine.level) return Integer.compare(theirs.level, mine.level);
            return 0;
        }
        // Without progress on both sides (a copy from an older version): the newer save counts as further along.
        if (mineSaved > 0 && theirsSaved > 0 && Math.abs(theirsSaved - mineSaved) > 60_000) {
            return Long.compare(theirsSaved, mineSaved);
        }
        return 0;
    }

    /**
     * Another device's save is in the sync folder: the two side by side, and the player picks. The one behind is marked
     * in amber, and choosing it asks once more. Using the other device's save restarts the game; keeping this one
     * sends it to the folder over the other copy (that device then asks the same at its next start).
     */
    static AlertDialog askConflict(RuntimeActivity activity, Marker remote) {
        SharedPreferences prefs = prefs(activity);
        long localTime = localSaved(activity);
        boolean hasSave = SaveBackups.hasSave(activity);
        Summary mine = Summary.parse(prefs.getString(LOCAL_SUMMARY, ""));
        Summary theirs = Summary.parse(remote.summary);
        int ahead = hasSave ? ahead(mine, localTime, theirs, remote.saved) : 1;
        android.text.SpannableStringBuilder text = new android.text.SpannableStringBuilder();
        appendSide(activity, text, activity.getString(R.string.sync_side_other, remote.deviceName), remote.when(),
            theirs, ahead < 0);
        text.append("\n\n");
        if (hasSave) {
            appendSide(activity, text, activity.getString(R.string.sync_side_this, deviceName(activity)),
                localTime > 0 ? SaveBackups.label(localTime) : "?", mine, ahead > 0);
        } else {
            text.append(activity.getString(R.string.sync_side_this_none));
        }
        text.append("\n\n");
        if (ahead != 0 && hasSave) {
            int start = text.length();
            text.append(activity.getString(ahead > 0 ? R.string.sync_this_behind : R.string.sync_other_behind,
                remote.deviceName));
            text.setSpan(new android.text.style.ForegroundColorSpan(RuntimeActivity.PAUSE_AMBER), start, text.length(),
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, text.length(),
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.append("\n\n");
        }
        text.append(activity.getString(R.string.sync_choice_note));
        Log.i(TAG, "save sync: asking (other " + remote.summary + " " + remote.when() + "; this "
            + prefs.getString(LOCAL_SUMMARY, "") + "; ahead " + ahead + ")");
        return new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.sync_conflict_title))
            .setMessage(text)
            .setCancelable(false)
            .setPositiveButton(activity.getString(R.string.sync_use_other, remote.deviceName), (d, which) -> {
                if (ahead < 0) {
                    confirmBehind(activity, activity.getString(R.string.sync_confirm_other, remote.deviceName),
                        () -> takeAndRestart(activity, remote));
                } else {
                    takeAndRestart(activity, remote);
                }
            })
            .setNegativeButton(activity.getString(R.string.sync_keep_this), (d, which) -> {
                if (ahead > 0) {
                    confirmBehind(activity, activity.getString(R.string.sync_confirm_this, remote.deviceName),
                        () -> sendInBackground(activity, true, true));
                } else {
                    sendInBackground(activity, true, true);
                }
            })
            .setNeutralButton(activity.getString(R.string.backup_not_now), null)
            .show();
    }

    /**
     * Development test of the comparison (debug launches: --es DS2_SYNC_DIALOG_TEST sm=1000,sl=5[,click]): once a
     * character is loaded, notes its progress as this device's and shows the dialog against a made-up copy from
     * "Test device" with that progress, saved an hour ago; "click" presses "Use the save from Test device" 4 s later
     * (the second question when it is behind). Never reaches the sync folder: Use fails with "No sync folder".
     */
    static void dialogTest(RuntimeActivity activity, android.os.Handler handler, String spec) {
        handler.postDelayed(new Runnable() {
            int tries;

            @Override
            public void run() {
                String live;
                try {
                    live = RuntimeActivity.nativeSaveSummary();
                } catch (Throwable e) {
                    live = "";
                }
                if ((live == null || live.isEmpty()) && ++tries < 120) {
                    handler.postDelayed(this, 2000);
                    return;
                }
                Log.i(TAG, "save sync test: live progress '" + live + "'");
                if (live != null && !live.isEmpty()) prefs(activity).edit().putString(LOCAL_SUMMARY, live).commit();
                String summary = spec.replace(',', ';').replace(";click", "");  // commas: adb shell splits at ';'
                Marker fake = Marker.parse("id=test-" + System.currentTimeMillis() + "\ndevice=test-device\n"
                    + "device_name=Test device\nsaved=" + (System.currentTimeMillis() - 3600_000L) + "\nsummary="
                    + summary + "\nfile=1 00000000000000000000000000000000 x/465307E4/y\n");
                handler.postDelayed(() -> {
                    AlertDialog dialog = askConflict(activity, fake);
                    if (spec.contains("click")) {
                        handler.postDelayed(() -> {
                            Log.i(TAG, "save sync test: pressing Use");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
                        }, 4000);
                    }
                }, 8000);
            }
        }, 5000);
    }

    private static void appendSide(Context context, android.text.SpannableStringBuilder text, String title, String when,
                                   Summary summary, boolean behind) {
        int start = text.length();
        text.append(title);
        text.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, text.length(),
            android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.append("\n").append(summary.describe(context)).append(context.getString(R.string.sync_saved_at, when));
        if (behind) {
            text.setSpan(new android.text.style.ForegroundColorSpan(RuntimeActivity.PAUSE_AMBER), start, text.length(),
                android.text.Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }

    /** Choosing the save that is behind: once more (Cancel goes back to nothing chosen; asked again next start). */
    private static void confirmBehind(RuntimeActivity activity, String message, Runnable go) {
        new AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.sync_confirm_title))
            .setMessage(message)
            .setPositiveButton(activity.getString(R.string.sync_confirm_yes), (d, which) -> go.run())
            .setNegativeButton(android.R.string.cancel, null)
            .show();
    }

    /** A copy from another device while the game runs (Sync now): the same comparison. */
    static void offerTake(RuntimeActivity activity, Marker remote) {
        askConflict(activity, remote);
    }

    private static void takeAndRestart(RuntimeActivity activity, Marker remote) {
        new Thread(() -> {
            String error = null;
            try {
                prepareTake(activity, remote);
            } catch (Incomplete e) {
                error = activity.getString(R.string.sync_incomplete, remote.deviceName);
            } catch (IOException | RuntimeException e) {
                error = activity.getString(R.string.sync_failed, String.valueOf(e.getMessage()));
            }
            String failure = error;
            activity.runOnUiThread(() -> {
                if (failure != null) {
                    Toast.makeText(activity, failure, Toast.LENGTH_LONG).show();
                    return;
                }
                activity.restartGame();
            });
        }, "DS2 save sync take").start();
    }

    /** Sends this device's save now (force: even unchanged; overwrite: over another device's copy). */
    static void sendInBackground(RuntimeActivity activity, boolean force, boolean overwrite) {
        new Thread(() -> {
            String message;
            Marker conflict = null;
            try {
                message = activity.getString(export(activity, force, overwrite) ? R.string.sync_sent_toast
                                                                                : R.string.sync_up_to_date);
            } catch (Conflict e) {
                conflict = e.remote;
                message = null;
            } catch (SaveBackups.SaveChanged e) {
                message = activity.getString(R.string.backup_raced);
            } catch (IOException | RuntimeException e) {
                message = activity.getString(R.string.sync_failed, String.valueOf(e.getMessage()));
            }
            String shown = message;
            Marker other = conflict;
            activity.runOnUiThread(() -> {
                if (other != null) askConflict(activity, other);
                else Toast.makeText(activity, shown, Toast.LENGTH_LONG).show();
            });
        }, "DS2 save sync").start();
    }

    /** CTRL's "Sync now" (and a newly picked folder): take, send or ask, whichever applies. */
    static void syncNow(RuntimeActivity activity) {
        new Thread(() -> {
            Marker remote = readRemote(activity);
            SharedPreferences prefs = prefs(activity);
            boolean remoteNew = remote != null && !remote.id.equals(prefs.getString(LAST_ID, ""))
                && !remote.device.equals(deviceId(activity));
            activity.runOnUiThread(() -> {
                if (remoteNew) askConflict(activity, remote);
                else sendInBackground(activity, prefs.getString(LAST_ID, "").isEmpty(), false);
            });
        }, "DS2 save sync now").start();
    }
}
