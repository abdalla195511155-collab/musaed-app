package dev.musaed.app;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import android.widget.TextView;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** A platform-only reader in the test APK. It must start without the app's classpath. */
public final class TestWorkbookReader extends Activity {
    private static final String XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        TextView label = new TextView(this);
        label.setText("Reading workbook");
        label.setTextSize(22f);
        setContentView(label);
        new Thread(() -> {
            String result;
            try {
                int sheets = verifyWorkbook();
                result = "Workbook verified: " + sheets + " sheets";
            } catch (Exception failure) {
                android.util.Log.e("MusaedShots", "Reader verification failed", failure);
                result = "Workbook could not be read";
            }
            final String status = result;
            runOnUiThread(() -> label.setText(status));
        }, "test-workbook-reader").start();
    }

    /** How many worksheets the granted workbook holds. Every one, not a range that stops at four. */
    private int verifyWorkbook() throws IOException {
        Intent intent = getIntent();
        Uri uri = intent.getData();
        String[] uidPackages = getPackageManager().getPackagesForUid(Process.myUid());
        if (!"dev.musaed.app.test".equals(getPackageName())
                || uidPackages == null || Arrays.asList(uidPackages).contains("dev.musaed.app")
                || !Intent.ACTION_VIEW.equals(intent.getAction())
                || uri == null || !"content".equals(uri.getScheme())
                || !"dev.musaed.app.artifacts".equals(uri.getAuthority())
                || !XLSX.equals(intent.getType())) {
            throw new IOException("Expected a workbook from Musaed in a separate app UID");
        }
        InputStream granted = getContentResolver().openInputStream(uri);
        if (granted == null) throw new IOException("No stream for granted workbook");
        int sheets = 0;
        try (ZipInputStream zip = new ZipInputStream(granted)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                // Every worksheet: a pattern that stops at sheet4 counted four out of seven and
                // said "4 sheets" over a workbook that had seven, which is a check that cannot fail.
                if (entry.getName().matches("xl/worksheets/sheet[0-9]+\\.xml")) sheets++;
            }
        }
        if (sheets < 1) throw new IOException("The granted workbook holds no worksheets");
        return sheets;
    }
}
