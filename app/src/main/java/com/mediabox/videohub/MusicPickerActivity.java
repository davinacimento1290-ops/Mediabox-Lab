package com.mediabox.videohub;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

import java.util.ArrayList;

public class MusicPickerActivity extends Activity {
    private static final int REQUEST_AUDIO_FILES = 6201;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("audio/*");
        picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        picker.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        try {
            startActivityForResult(picker, REQUEST_AUDIO_FILES);
        } catch (Exception e) {
            Toast.makeText(this, "Não foi possível abrir o seletor de arquivos.", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_AUDIO_FILES) return;
        if (resultCode != RESULT_OK || data == null) {
            finish();
            return;
        }

        ArrayList<String> selected = new ArrayList<>();
        if (data.getClipData() != null) {
            for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                Uri uri = data.getClipData().getItemAt(i).getUri();
                keepReadPermission(uri);
                selected.add(uri.toString());
            }
        } else if (data.getData() != null) {
            Uri uri = data.getData();
            keepReadPermission(uri);
            selected.add(uri.toString());
        }

        if (!selected.isEmpty()) {
            Intent service = new Intent(this, FloatingOverlayService.class);
            service.setAction(FloatingOverlayService.ACTION_ADD_TRACKS);
            service.putStringArrayListExtra("music_uris", selected);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
                else startService(service);
                Toast.makeText(this, selected.size() + " música(s) adicionada(s) ao MEDIABOX.", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Não foi possível adicionar as músicas. Ative o flutuante novamente.", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }

    private void keepReadPermission(Uri uri) {
        try {
            getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (Exception ignored) {
            // Alguns provedores não oferecem permissão persistente; o arquivo continua acessível nesta sessão.
        }
    }
}
