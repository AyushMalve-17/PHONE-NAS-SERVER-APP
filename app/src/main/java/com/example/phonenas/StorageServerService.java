package com.example.phonenas;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import java.io.File;
import java.io.IOException;

public class StorageServerService extends Service {

    public static volatile boolean isRunning = false;
    private static final String CHANNEL_ID = "phonenas_java_channel";
    private static final int NOTIFICATION_ID = 101;

    private JavaStorageServer httpServer;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private NsdManager nsdManager;
    private NsdManager.RegistrationListener registrationListener;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SharedPreferences prefs = getSharedPreferences("phonenas_java_prefs", MODE_PRIVATE);

        int port = intent != null ? intent.getIntExtra("PORT", prefs.getInt("port", 8080))
                : prefs.getInt("port", 8080);
        String username = intent != null && intent.hasExtra("USERNAME")
                ? intent.getStringExtra("USERNAME") : prefs.getString("username", "admin");
        String password = intent != null && intent.hasExtra("PASSWORD")
                ? intent.getStringExtra("PASSWORD") : prefs.getString("password", "phonenas");
        String rootPath = intent != null && intent.hasExtra("ROOT_PATH")
                ? intent.getStringExtra("ROOT_PATH")
                : Environment.getExternalStorageDirectory().getAbsolutePath();

        startForeground(NOTIFICATION_ID, buildNotification(port));
        acquireLocks();
        startHttpServer(port, new File(rootPath), username, password);
        registerMdnsService(port);

        isRunning = true;
        return START_STICKY;
    }

    private void startHttpServer(int port, File rootDir, String username, String password) {
        stopHttpServer();
        try {
            httpServer = new JavaStorageServer(port, rootDir, username, password);
            httpServer.start(5000, false);
        } catch (IOException e) {
            e.printStackTrace();
            stopSelf();
        }
    }

    private void stopHttpServer() {
        if (httpServer != null) {
            httpServer.stop();
            httpServer = null;
        }
    }

    private void registerMdnsService(int port) {
        try {
            nsdManager = (NsdManager) getSystemService(Context.NSD_SERVICE);
            NsdServiceInfo serviceInfo = new NsdServiceInfo();
            serviceInfo.setServiceName("PhoneNAS");
            serviceInfo.setServiceType("_http._tcp.");
            serviceInfo.setPort(port);

            registrationListener = new NsdManager.RegistrationListener() {
                @Override public void onServiceRegistered(NsdServiceInfo info) {}
                @Override public void onRegistrationFailed(NsdServiceInfo info, int errorCode) {}
                @Override public void onServiceUnregistered(NsdServiceInfo info) {}
                @Override public void onUnregistrationFailed(NsdServiceInfo info, int errorCode) {}
            };
            nsdManager.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, registrationListener);
        } catch (Exception ignored) {
        }
    }

    private void unregisterMdnsService() {
        if (nsdManager != null && registrationListener != null) {
            try {
                nsdManager.unregisterService(registrationListener);
            } catch (Exception ignored) {
            }
            registrationListener = null;
        }
    }

    private void acquireLocks() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneNAS::JavaWakeLock");
            wakeLock.acquire();
        }

        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null && wifiLock == null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "PhoneNAS::JavaWifiLock");
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
            wakeLock = null;
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
            wifiLock = null;
        }
    }

    private Notification buildNotification(int port) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "PhoneNAS Server", NotificationManager.IMPORTANCE_LOW);
        if (nm != null) {
            nm.createNotificationChannel(channel);
        }

        return new Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("PhoneNAS Server Active")
                .setContentText("Serving storage on port " + port)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        unregisterMdnsService();
        stopHttpServer();
        releaseLocks();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
