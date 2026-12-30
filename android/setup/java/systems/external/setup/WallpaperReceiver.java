package systems.external.setup;

import android.app.WallpaperManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.view.Display;
import java.io.FileInputStream;
import java.io.InputStream;

/** Sets the home and lock screen wallpaper to the file phone-setup pushed, and answers "set" or the error. */
public final class WallpaperReceiver extends BroadcastReceiver {
    private static final String FILE = "/data/local/tmp/phone-setup-wallpaper";

    @Override
    public void onReceive(final Context context, Intent intent) {
        final PendingResult result = goAsync();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String answer = "set";
                try (InputStream picture = new FileInputStream(FILE)) {
                    int id = WallpaperManager.getInstance(context).setStream(
                            picture, middle(context), false, WallpaperManager.FLAG_SYSTEM | WallpaperManager.FLAG_LOCK);
                    if (id == 0) {
                        answer = "refused";
                    }
                } catch (Exception e) {
                    answer = e.toString();
                }
                result.setResultData(answer);
                result.finish();
            }
        }).start();
    }

    /** The middle of the picture in the screen's shape. Left to itself, Android shows the left side. */
    private static Rect middle(Context context) {
        BitmapFactory.Options picture = new BitmapFactory.Options();
        picture.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(FILE, picture);
        Point screen = new Point();
        context.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(screen);
        int across = Math.min(screen.x, screen.y);
        int down = Math.max(screen.x, screen.y);
        int width = Math.min(picture.outWidth, picture.outHeight * across / down);
        int height = Math.min(picture.outHeight, picture.outWidth * down / across);
        int left = (picture.outWidth - width) / 2;
        int top = (picture.outHeight - height) / 2;
        return new Rect(left, top, left + width, top + height);
    }
}
