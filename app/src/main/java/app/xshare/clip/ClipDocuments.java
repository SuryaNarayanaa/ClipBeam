package app.xshare.clip;

import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract.Document;
import android.provider.DocumentsContract.Root;
import android.provider.DocumentsProvider;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.UUID;

public final class ClipDocuments extends DocumentsProvider {
    private static final String ROOT = "prepared";
    private static final String DIR = "picked-clips";
    private static final String ROOT_MIMES = "video/*\nimage/*\naudio/*";
    private static final String[] ROOT_COLS = {Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS,
            Root.COLUMN_TITLE, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES, Root.COLUMN_ICON};
    private static final String[] DOC_COLS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_FLAGS,
            Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};

    static File stage(Context context, File source) throws IOException {
        File dir = new File(context.getCacheDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("No staging directory");
        File temp = File.createTempFile("staging-", ".tmp", dir);
        String ext = PickerClip.extensionOf(source.getName());
        String label = String.format(Locale.ROOT, "ClipBeam-clip-%d-%s.%s",
                System.currentTimeMillis(), UUID.randomUUID().toString().substring(0, 8), ext);
        File output = new File(dir, label);
        try {
            Files.copy(source.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING);
            if (!temp.renameTo(output)) throw new IOException("Could not prepare media for picker");
        } finally {
            temp.delete();
        }
        File[] existing = dir.listFiles();
        if (existing != null) {
            for (File f : existing) if (!f.equals(output)) f.delete();
        }
        return output;
    }

    static void prune(Context context) {
        File[] files = new File(context.getCacheDir(), DIR).listFiles();
        if (files == null) return;
        for (File f : files) if (PickerClip.expired(f.lastModified(), System.currentTimeMillis())) f.delete();
    }

    @Override public boolean onCreate() { return true; }

    @Override public Cursor queryRoots(String[] projection) {
        MatrixCursor c = new MatrixCursor(projection == null ? ROOT_COLS : projection);
        c.newRow().add(Root.COLUMN_ROOT_ID, ROOT).add(Root.COLUMN_FLAGS, Root.FLAG_LOCAL_ONLY)
                .add(Root.COLUMN_TITLE, "ClipBeam").add(Root.COLUMN_DOCUMENT_ID, ROOT)
                .add(Root.COLUMN_MIME_TYPES, ROOT_MIMES).add(Root.COLUMN_ICON, R.mipmap.ic_launcher);
        return c;
    }

    @Override public Cursor queryDocument(String id, String[] projection) throws FileNotFoundException {
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_COLS : projection);
        if (ROOT.equals(id)) {
            c.newRow().add(Document.COLUMN_DOCUMENT_ID, ROOT).add(Document.COLUMN_FLAGS, 0)
                    .add(Document.COLUMN_DISPLAY_NAME, "ClipBeam").add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR);
        } else addFile(c, file(id));
        return c;
    }

    @Override public Cursor queryChildDocuments(String id, String[] projection, String sort) throws FileNotFoundException {
        if (!ROOT.equals(id)) throw new FileNotFoundException();
        MatrixCursor c = new MatrixCursor(projection == null ? DOC_COLS : projection);
        File[] files = new File(getContext().getCacheDir(), DIR).listFiles();
        if (files != null) {
            java.util.Arrays.sort(files, java.util.Comparator.comparingLong(File::lastModified).reversed());
            for (File f : files) if (visible(f)) addFile(c, f);
        }
        return c;
    }

    @Override public ParcelFileDescriptor openDocument(String id, String mode, CancellationSignal cancel)
            throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("Read-only content");
        if (cancel != null) cancel.throwIfCanceled();
        return ParcelFileDescriptor.open(file(id), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private File file(String id) throws FileNotFoundException {
        if (!PickerClip.validName(id)) throw new FileNotFoundException();
        File file = new File(new File(getContext().getCacheDir(), DIR), id);
        if (!visible(file)) throw new FileNotFoundException();
        return file;
    }

    private static boolean visible(File f) {
        return PickerClip.validName(f.getName()) && f.isFile()
                && !PickerClip.expired(f.lastModified(), System.currentTimeMillis());
    }

    private static void addFile(MatrixCursor c, File f) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, f.getName()).add(Document.COLUMN_FLAGS, 0)
                .add(Document.COLUMN_DISPLAY_NAME, f.getName())
                .add(Document.COLUMN_MIME_TYPE, PickerClip.mimeTypeForName(f.getName()))
                .add(Document.COLUMN_SIZE, f.length()).add(Document.COLUMN_LAST_MODIFIED, f.lastModified());
    }
}
