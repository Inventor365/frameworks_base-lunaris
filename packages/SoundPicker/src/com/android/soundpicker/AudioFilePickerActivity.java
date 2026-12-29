/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package com.android.soundpicker;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.widget.Toast;

import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lets the user pick an audio file, copies it into the ringtone, notification or alarm folder and
 * returns its media URI like {@link RingtoneManager#ACTION_RINGTONE_PICKER} does. The copy keeps
 * the sound playable after the original file moves or the picker's URI grant ends.
 */
public class AudioFilePickerActivity extends Activity {
    private static final String TAG = "AudioFilePicker";
    private static final int REQUEST_FILE = 1;

    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setResult(RESULT_CANCELED);
        if (savedInstanceState != null) return;  // The file picker is already open.
        final Intent chooseFile = new Intent(Intent.ACTION_GET_CONTENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"audio/*", "application/ogg"});
        try {
            startActivityForResult(chooseFile, REQUEST_FILE);
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "No file picker", e);
            fail();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        final Uri file = data == null ? null : data.getData();
        if (requestCode != REQUEST_FILE || resultCode != RESULT_OK || file == null) {
            finish();
            return;
        }
        final int type = getIntent().getIntExtra(
                RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION);
        mExecutor.execute(() -> {
            Uri added = null;
            try {
                added = new RingtoneManager(getApplicationContext())
                        .addCustomExternalRingtone(file, type);
            } catch (IOException | RuntimeException e) {
                Log.e(TAG, "Unable to add the sound", e);
            }
            final Uri sound = added;
            runOnUiThread(() -> {
                if (sound == null) {
                    fail();
                    return;
                }
                setResult(RESULT_OK, new Intent()
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, sound));
                finish();
            });
        });
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mExecutor.shutdown();
    }

    private void fail() {
        Toast.makeText(this, R.string.unable_to_add_ringtone, Toast.LENGTH_SHORT).show();
        finish();
    }
}
