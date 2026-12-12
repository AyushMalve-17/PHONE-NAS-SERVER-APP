package com.example.phonenas;

import android.Manifest;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.Settings;
import android.text.format.Formatter;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {

    private MaterialCardView cardPermissionWarning;
    private MaterialCardView cardBatteryWarning;
    private TextView tvServerStatus;
    private TextView tvServerUrl;
    private TextView tvStorageStats;
    private TextView tvBatteryStats;
    private ProgressBar progressStorage;
    private MaterialButton btnToggleServer;
    private TextInputEditText etPort;
    private TextInputEditText etUsername;
    private TextInputEditText etPassword;

    private SharedPreferences prefs;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String> notificationPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> refreshUiState());

    private final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0);
            int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);

            int pct = (level >= 0 && scale > 0) ? (level * 100) / scale : 0;
            float tempC = tempTenths / 10.0f;
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;

            String info = String.format(Locale.US, "Battery: %d%%%s | Temp: %.1f°C",
                    pct, charging ? " (Plugged In)" : "", tempC);
            if (tempC >= 40.0f) {
                info += " [HIGH TEMP]";
            }
            tvBatteryStats.setText(info);
        }
    };

    private final Runnable periodicRefresh = new Runnable() {
        @Override
        public void run() {
            refreshUiState();
            uiHandler.postDelayed(this, 3000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences("phonenas_java_prefs", MODE_PRIVATE);

        cardPermissionWarning = findViewById(R.id.cardPermissionWarning);
        cardBatteryWarning = findViewById(R.id.cardBatteryWarning);
        tvServerStatus = findViewById(R.id.tvServerStatus);
        tvServerUrl = findViewById(R.id.tvServerUrl);
        tvStorageStats = findViewById(R.id.tvStorageStats);
        tvBatteryStats = findViewById(R.id.tvBatteryStats);
        progressStorage = findViewById(R.id.progressStorage);
        btnToggleServer = findViewById(R.id.btnToggleServer);
        etPort = findViewById(R.id.etPort);
        etUsername = findViewById(R.id.etUsername);
        etPassword = findViewById(R.id.etPassword);

        // Load saved config
        etPort.setText(String.valueOf(prefs.getInt("port", 8080)));
        etUsername.setText(prefs.getString("username", "admin"));
        etPassword.setText(prefs.getString("password", "phonenas"));

        findViewById(R.id.btnGrantStorage).setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Intent intent = new Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(intent);
            }
        });

        findViewById(R.id.btnDisableBatteryOpt).setOnClickListener(v -> {
            Intent intent = new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
        });

        findViewById(R.id.btnCopyUrl).setOnClickListener(v ->
                copyUrlToClipboard(tvServerUrl.getText().toString()));

        findViewById(R.id.btnShowQr).setOnClickListener(v -> showQrCodeDialog());

        btnToggleServer.setOnClickListener(v -> toggleServer());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
        }

        registerReceiver(batteryReceiver, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshUiState();
        uiHandler.post(periodicRefresh);
    }

    @Override
    protected void onPause() {
        uiHandler.removeCallbacks(periodicRefresh);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(batteryReceiver);
        super.onDestroy();
    }

    private void copyUrlToClipboard(String url) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("PhoneNAS URL", url));
            Toast.makeText(this, "Copied " + url, Toast.LENGTH_SHORT).show();
        }
    }

    private void showQrCodeDialog() {
        String url = getCurrentAccessUrl();
        tvServerUrl.setText(url);
        Bitmap qrBitmap;
        try {
            qrBitmap = QrCodeGenerator.encodeToBitmap(url, 720);
        } catch (IllegalArgumentException e) {
            Toast.makeText(this, "Unable to generate QR code: " + e.getMessage(), Toast.LENGTH_SHORT).show();
            return;
        }

        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_qr_code, null);
        ImageView ivQrCode = dialogView.findViewById(R.id.ivQrCode);
        TextView tvQrUrl = dialogView.findViewById(R.id.tvQrUrl);
        TextView tvQrWarning = dialogView.findViewById(R.id.tvQrWarning);

        ivQrCode.setImageBitmap(qrBitmap);
        tvQrUrl.setText(url);

        if (url.contains("No Wi-Fi") || url.contains("0.0.0.0")) {
            tvQrWarning.setText("Connect to Wi-Fi first to get a scannable network address.");
            tvQrWarning.setVisibility(View.VISIBLE);
        } else if (!StorageServerService.isRunning) {
            tvQrWarning.setText("Server is stopped. Start the server so other devices can connect.");
            tvQrWarning.setVisibility(View.VISIBLE);
        } else {
            tvQrWarning.setVisibility(View.GONE);
        }

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setView(dialogView)
                .create();

        dialogView.findViewById(R.id.btnQrCopy).setOnClickListener(v -> copyUrlToClipboard(url));
        dialogView.findViewById(R.id.btnQrClose).setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private void toggleServer() {
        Intent serviceIntent = new Intent(this, StorageServerService.class);

        if (StorageServerService.isRunning) {
            stopService(serviceIntent);
            StorageServerService.isRunning = false;
        } else {
            int port = 8080;
            try {
                port = Integer.parseInt(String.valueOf(etPort.getText()).trim());
            } catch (NumberFormatException ignored) {
            }
            String username = String.valueOf(etUsername.getText()).trim();
            String password = String.valueOf(etPassword.getText()).trim();

            prefs.edit()
                    .putInt("port", port)
                    .putString("username", username)
                    .putString("password", password)
                    .apply();

            serviceIntent.putExtra("PORT", port);
            serviceIntent.putExtra("USERNAME", username);
            serviceIntent.putExtra("PASSWORD", password);
            serviceIntent.putExtra("ROOT_PATH", Environment.getExternalStorageDirectory().getAbsolutePath());

            ContextCompat.startForegroundService(this, serviceIntent);
            StorageServerService.isRunning = true;
        }
        refreshUiState();
    }

    private void refreshUiState() {
        boolean hasAllFiles = Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager();
        cardPermissionWarning.setVisibility(hasAllFiles ? View.GONE : View.VISIBLE);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean batteryIgnored = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        cardBatteryWarning.setVisibility(batteryIgnored ? View.GONE : View.VISIBLE);

        boolean running = StorageServerService.isRunning;
        btnToggleServer.setEnabled(hasAllFiles);
        btnToggleServer.setText(running ? "Stop Server" : "Start Server");
        tvServerStatus.setText(running ? "SERVER ONLINE" : "SERVER STOPPED");
        tvServerStatus.setTextColor(running ? 0xFF4CAF50 : 0xFFA0A8B4);

        etPort.setEnabled(!running);
        etUsername.setEnabled(!running);
        etPassword.setEnabled(!running);

        tvServerUrl.setText(getCurrentAccessUrl());

        // Update storage stats
        StatFs stat = new StatFs(Environment.getExternalStorageDirectory().getPath());
        long totalBytes = stat.getBlockSizeLong() * stat.getBlockCountLong();
        long availBytes = stat.getBlockSizeLong() * stat.getAvailableBlocksLong();
        long usedBytes = totalBytes - availBytes;

        int pct = totalBytes > 0 ? (int) ((usedBytes * 100) / totalBytes) : 0;
        progressStorage.setProgress(pct);
        tvStorageStats.setText("Used: " + Formatter.formatShortFileSize(this, usedBytes)
                + " / Total: " + Formatter.formatShortFileSize(this, totalBytes));
    }

    private String getCurrentAccessUrl() {
        String portStr = String.valueOf(etPort.getText()).trim();
        if (portStr.isEmpty()) {
            portStr = "8080";
        }
        return "http://" + getLocalWifiIp() + ":" + portStr;
    }

    private String getLocalWifiIp() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return "0.0.0.0";
        Network network = cm.getActiveNetwork();
        if (network == null) return "No Wi-Fi";
        NetworkCapabilities caps = cm.getNetworkCapabilities(network);
        if (caps == null || (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && !caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) {
            return "No Wi-Fi";
        }
        LinkProperties props = cm.getLinkProperties(network);
        if (props == null) return "0.0.0.0";
        for (LinkAddress linkAddress : props.getLinkAddresses()) {
            InetAddress addr = linkAddress.getAddress();
            if (addr instanceof Inet4Address && !addr.isLoopbackAddress()) {
                return addr.getHostAddress();
            }
        }
        return "0.0.0.0";
    }
}
