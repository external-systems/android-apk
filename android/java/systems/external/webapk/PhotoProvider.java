package systems.external.webapk;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Where the camera app puts a photo the page asked for: a file in this app's
 * cache, never the phone's gallery. Not exported; the camera app gets access
 * to the one photo it is asked for (MainActivity.takePhoto).
 */
public final class PhotoProvider extends ContentProvider {
    private static final long KEEP_MS = 24L * 60 * 60 * 1000;

    /** A new, empty place for a photo. Deletes photos older than a day. */
    static Uri newPhoto(Context context) {
        File dir = dir(context);
        dir.mkdirs();
        long now = System.currentTimeMillis();
        File[] old = dir.listFiles();
        if (old != null) {
            for (File file : old) {
                if (now - file.lastModified() > KEEP_MS) {
                    file.delete();
                }
            }
        }
        return new Uri.Builder().scheme("content")
                .authority(context.getPackageName() + ".photos")
                .appendPath("photo-" + now + ".jpg").build();
    }

    static boolean isTaken(Context context, Uri photo) {
        return new File(dir(context), photo.getLastPathSegment()).length() > 0;
    }

    private static File dir(Context context) {
        return new File(context.getCacheDir(), "photos");
    }

    private File file(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (uri.getPathSegments().size() != 1 || !name.matches("photo-[0-9]+\\.jpg")) {
            throw new FileNotFoundException("no such photo");
        }
        return new File(dir(getContext()), name);
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.parseMode(mode));
    }

    @Override
    public String getType(Uri uri) {
        return "image/jpeg";
    }

    /** The name and size, which WebView passes on to the page. */
    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File file;
        try {
            file = file(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] columns = projection != null ? projection
                : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(columns[i])) {
                row[i] = file.getName();
            } else if (OpenableColumns.SIZE.equals(columns[i])) {
                row[i] = file.length();
            }
        }
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        cursor.addRow(row);
        return cursor;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
