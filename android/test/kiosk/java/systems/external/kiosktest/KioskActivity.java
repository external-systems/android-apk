package systems.external.kiosktest;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;

/**
 * Starts the app named by the extra "app" locked to the screen, as MDMesh's
 * kiosk does: the same features, and only the apps in "app" and "also".
 */
public final class KioskActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        lock(getIntent());
    }

    /** Android does not finish the last task of a locked phone: this one may still be there. */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        lock(intent);
    }

    private void lock(Intent intent) {
        String app = intent.getStringExtra("app");
        String also = intent.getStringExtra("also");
        DevicePolicyManager policy = getSystemService(DevicePolicyManager.class);
        ComponentName owner = new ComponentName(this, OwnerReceiver.class);
        policy.setLockTaskPackages(owner, also == null
                ? new String[] {app, getPackageName()}
                : new String[] {app, getPackageName(), also});
        policy.setLockTaskFeatures(owner, DevicePolicyManager.LOCK_TASK_FEATURE_HOME
                | DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW
                | DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
                | DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD
                | DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS);
        ActivityOptions options = ActivityOptions.makeBasic();
        options.setLockTaskEnabled(true);
        startActivity(getPackageManager().getLaunchIntentForPackage(app)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle());
        finish();
    }
}
