package org.blender.blender;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/** Signature-protected file transport for the native Blender editor. */
public final class OrionBridgeProvider extends ContentProvider {
    private static final String ORION_PACKAGE = "com.legion.orion.rebuild";
    private static final String PERMISSION = "com.legion.orion.permission.BLENDER_BRIDGE";
    private static final int SCRIPT_LIMIT = 128 * 1024;
    private static final int STATUS_LIMIT = 256 * 1024;
    private static final int PENDING_LIMIT = 16;
    private static final int ARTIFACT_LIMIT = 64;
    private static final Pattern JOB_ID = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern ARTIFACT_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,95}");
    private File root;

    @Override
    public boolean onCreate() {
        try {
            root = new File(getContext().getFilesDir(), "orion-bridge").getCanonicalFile();
            return true;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot resolve Blender's private storage.", failure);
        }
    }

    private void checkCaller() {
        Context context = getContext();
        context.enforceCallingPermission(PERMISSION, "Blender requires Orion's bridge permission.");
        PackageManager packages = context.getPackageManager();
        if (!ORION_PACKAGE.equals(getCallingPackage())
            || packages.checkSignatures(Binder.getCallingUid(), android.os.Process.myUid())
                != PackageManager.SIGNATURE_MATCH) {
            throw new SecurityException("Only the paired Orion app can use the Blender bridge.");
        }
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        checkCaller();
        try {
            switch (method) {
                case "submit":
                    return submit(extras);
                case "status":
                    return status(arg);
                default:
                    return error("Unknown Blender bridge operation.");
            }
        } catch (IOException | JSONException failure) {
            return error("Blender's private job storage is unavailable.");
        }
    }

    private synchronized Bundle submit(Bundle extras) throws IOException, JSONException {
        String action = extras == null ? null : extras.getString("action");
        if (!"python".equals(action) && !"inspect".equals(action)) {
            return error("Choose a Blender Python or inspect job.");
        }
        String script = extras.getString("script", "");
        if ("python".equals(action)
            && (script.trim().isEmpty() || script.getBytes(StandardCharsets.UTF_8).length > SCRIPT_LIMIT)) {
            return error("Use a nonempty Blender Python script up to 128 KiB.");
        }
        File inbox = new File(root, "pending");
        Files.createDirectories(inbox.toPath());
        String[] pending = inbox.list((directory, name) -> name.endsWith(".json"));
        if (pending == null || pending.length >= PENDING_LIMIT) {
            return error("Blender's job queue is full. Let the editor finish some jobs.");
        }

        String id = UUID.randomUUID().toString().replace("-", "");
        File job = jobDirectory(id);
        Files.createDirectories(new File(job, "out").toPath());
        JSONObject request = new JSONObject().put("action", action);
        if ("python".equals(action)) {
            request.put("script", script);
        }
        File temporary = new File(inbox, id + ".tmp");
        try {
            Files.write(temporary.toPath(), request.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(temporary.toPath(), new File(inbox, id + ".json").toPath(), StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary.toPath());
        }
        Bundle reply = success();
        reply.putString("id", id);
        return reply;
    }

    private Bundle status(String id) throws IOException, JSONException {
        if (id == null || !JOB_ID.matcher(id).matches()) {
            return error("Invalid Blender job ID.");
        }
        File job = jobDirectory(id);
        if (!job.isDirectory()) {
            return error("Blender job was not found.");
        }
        File status = new File(job, "status.json");
        Bundle reply = success();
        if (!status.isFile()) {
            reply.putString("state", "queued");
            reply.putStringArrayList("artifacts", new ArrayList<>());
            return reply;
        }
        if (status.length() > STATUS_LIMIT) {
            return error("Blender's status response exceeds the size limit.");
        }
        JSONObject state = new JSONObject(new String(Files.readAllBytes(status.toPath()), StandardCharsets.UTF_8));
        String phase = state.getString("state");
        reply.putString("state", phase);
        if (state.has("result")) reply.putString("result", state.getString("result"));
        if (state.has("error")) reply.putString("error", state.getString("error"));
        reply.putStringArrayList("artifacts",
            "succeeded".equals(phase) ? artifacts(job) : new ArrayList<>());
        return reply;
    }

    private File jobDirectory(String id) {
        return new File(new File(root, "jobs"), id);
    }

    private ArrayList<String> artifacts(File job) throws IOException {
        File output = new File(job, "out");
        ArrayList<String> names = new ArrayList<>();
        File[] files = output.listFiles();
        if (files != null && output.getAbsoluteFile().equals(output.getCanonicalFile())) {
            Arrays.sort(files, (left, right) -> left.getName().compareTo(right.getName()));
            for (File file : files) {
                if (names.size() == ARTIFACT_LIMIT) break;
                if (ARTIFACT_NAME.matcher(file.getName()).matches() && file.isFile()
                    && !Files.isSymbolicLink(file.toPath())) {
                    names.add(file.getName());
                }
            }
        }
        return names;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        checkCaller();
        List<String> parts = uri.getPathSegments();
        if (!"r".equals(mode) || parts.size() != 3 || !"jobs".equals(parts.get(0))
            || !JOB_ID.matcher(parts.get(1)).matches() || !ARTIFACT_NAME.matcher(parts.get(2)).matches()) {
            throw new FileNotFoundException("Invalid Blender artifact request.");
        }
        File artifact = new File(new File(jobDirectory(parts.get(1)), "out"), parts.get(2));
        try {
            if (!"succeeded".equals(status(parts.get(1)).getString("state"))
                || !artifact.getAbsoluteFile().equals(artifact.getCanonicalFile())) {
                throw new FileNotFoundException("Blender artifact is unavailable.");
            }
            FileDescriptor descriptor = Os.open(artifact.getPath(),
                OsConstants.O_RDONLY | OsConstants.O_CLOEXEC | OsConstants.O_NOFOLLOW | OsConstants.O_NONBLOCK, 0);
            try {
                if (!OsConstants.S_ISREG(Os.fstat(descriptor).st_mode)) {
                    throw new FileNotFoundException("Blender artifact is not a regular file.");
                }
                return ParcelFileDescriptor.dup(descriptor);
            } finally {
                Os.close(descriptor);
            }
        } catch (ErrnoException | IOException | JSONException failure) {
            FileNotFoundException error = new FileNotFoundException("Blender artifact is unavailable.");
            error.initCause(failure);
            throw error;
        }
    }

    private static Bundle success() {
        Bundle result = new Bundle();
        result.putBoolean("ok", true);
        return result;
    }

    private static Bundle error(String description) {
        Bundle result = new Bundle();
        result.putBoolean("ok", false);
        result.putString("error", description);
        return result;
    }

    @Override public String getType(Uri uri) { return null; }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        throw new UnsupportedOperationException();
    }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
