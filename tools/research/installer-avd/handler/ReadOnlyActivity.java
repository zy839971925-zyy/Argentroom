// SPDX-License-Identifier: GPL-3.0-only
package org.argentroom.test.apkreader;
import android.app.Activity;
import android.os.Bundle;
import android.os.Process;
import android.os.ParcelFileDescriptor;
import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.InputStream;
import java.security.MessageDigest;

public final class ReadOnlyActivity extends Activity {
 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  LinearLayout ui = new LinearLayout(this); ui.setOrientation(LinearLayout.VERTICAL); ui.setPadding(30, 80, 30, 30);
  TextView status = new TextView(this); status.setText("Reading test fixture. No installer."); ui.addView(status);
  Button back = new Button(this); back.setText("Return without installing"); back.setOnClickListener(v -> finish()); ui.addView(back); setContentView(ui);
  new Thread(() -> {
   try {
    Uri uri = getIntent().getData();
    if (!"application/vnd.android.package-archive".equals(getIntent().getType())) throw new AssertionError("wrong MIME");
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    long count = 0; byte[] buf = new byte[65536];
    try (InputStream in = getContentResolver().openInputStream(uri)) {
     int n; while ((n = in.read(buf)) >= 0) { md.update(buf, 0, n); count += n; }
    }
    StringBuilder hex = new StringBuilder(); for (byte b : md.digest()) hex.append(String.format("%02x", b & 0xff));
    boolean writeDenied = false, deleteDenied = false, siblingDenied = false;
    try (ParcelFileDescriptor file = getContentResolver().openFileDescriptor(uri, "rw")) {} catch (Exception e) { writeDenied = true; }
    try { getContentResolver().delete(uri, null, null); } catch (Exception e) { deleteDenied = true; }
    Uri sibling = uri.buildUpon().path("/verified/../probe-original-photo.dng").build();
    try (InputStream in = getContentResolver().openInputStream(sibling)) {} catch (Exception e) { siblingDenied = true; }
    String report = "PASS uid=" + Process.myUid() + " sha=" + hex + " size=" + count +
        " writeDenied=" + writeDenied + " deleteDenied=" + deleteDenied + " siblingDenied=" + siblingDenied;
    if (!writeDenied || !deleteDenied || !siblingDenied) throw new AssertionError(report);
    Log.i("InstallerReaderProbe", report);
    runOnUiThread(() -> status.setText(report));
   } catch (Throwable failure) { Log.e("InstallerReaderProbe", "FAIL", failure); runOnUiThread(() -> status.setText("Probe failed")); }
  }).start();
 }
}
