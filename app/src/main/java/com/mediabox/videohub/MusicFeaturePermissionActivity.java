package com.mediabox.videohub;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.content.pm.PackageManager;

/**
 * Small transparent bridge for user-initiated media permissions and cover selection.
 * Results are sent only to the app's own non-exported service.
 */
public final class MusicFeaturePermissionActivity extends Activity {
    public static final String EXTRA_MODE = "music_feature_mode";
    public static final String EXTRA_TRACK_URI = "music_feature_track_uri";
    public static final String ACTION_RESULT = "com.mediabox.videohub.MUSIC_FEATURE_RESULT";
    public static final String EXTRA_GRANTED = "music_feature_granted";
    public static final String EXTRA_SELECTED_URI = "music_feature_selected_uri";

    private static final int REQUEST_COVER = 7311;
    private static final int REQUEST_VISUALIZER = 7312;
    private String mode;
    private String trackUri;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        mode = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_MODE);
        trackUri = getIntent() == null ? "" : getIntent().getStringExtra(EXTRA_TRACK_URI);
        if ("cover".equals(mode)) {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            picker.addCategory(Intent.CATEGORY_OPENABLE);
            picker.setType("image/*");
            picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            try {
                startActivityForResult(picker, REQUEST_COVER);
            } catch (Exception error) {
                sendResult(false, null);
                finish();
            }
            return;
        }
        if ("visualizer".equals(mode)) {
            if (Build.VERSION.SDK_INT < 23
                    || checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                sendResult(true, null);
                finish();
            } else {
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, REQUEST_VISUALIZER);
            }
            return;
        }
        finish();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_COVER) return;
        Uri selected = resultCode == RESULT_OK && data != null ? data.getData() : null;
        if (selected != null) {
            try {
                getContentResolver().takePersistableUriPermission(selected,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) { }
        }
        sendResult(selected != null, selected);
        finish();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_VISUALIZER) {
            sendResult(results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED, null);
            finish();
        }
    }

    private void sendResult(boolean granted, Uri selected) {
        Intent result = new Intent(ACTION_RESULT);
        result.setPackage(getPackageName());
        result.putExtra(EXTRA_MODE, mode);
        result.putExtra(EXTRA_TRACK_URI, trackUri == null ? "" : trackUri);
        result.putExtra(EXTRA_GRANTED, granted);
        if (selected != null) result.putExtra(EXTRA_SELECTED_URI, selected.toString());
        sendBroadcast(result);
    }
}
