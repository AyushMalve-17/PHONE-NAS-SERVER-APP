# PhoneNAS

Turn your Android device into a lightweight local Network Attached Storage (NAS) server over Wi-Fi. Built natively in Java, PhoneNAS allows you to browse, upload, and download files on your Android device directly from any web browser on the same local network.

## Features

* **Local HTTP File Server:** Serves your device's storage over your local Wi-Fi network without cables or cloud services.
* **Background Execution:** Runs as an Android Foreground Service (`StorageServerService`) so file transfers continue even when the app is minimized or the screen is off.
* **Web-Based Interface:** Access and manage files from any PC, tablet, or smartphone browser on the same network.
* **Zero External Server Dependencies:** Powered by a lightweight, custom Java HTTP server (`JavaStorageServer`).

## Project Structure

```text
PhoneNAS/
├── app/
│   └── src/
│       └── main/
│           ├── java/com/example/phonenas/
│           │   ├── MainActivity.java           # UI controls, server toggle, IP/Port display & permissions
│           │   ├── StorageServerService.java   # Foreground service keeping the server alive
│           │   └── JavaStorageServer.java      # Core HTTP server handling file listing, uploads & downloads
│           ├── res/layout/
│           │   └── activity_main.xml           # Main application UI layout
│           └── AndroidManifest.xml             # App permissions (Storage, Internet, Foreground Service)
├── build.gradle
└── settings.gradle
```

## Tech Stack

* **Language:** Java
* **Platform:** Android SDK
* **Build System:** Gradle

## Getting Started

### Prerequisites

* Android Studio (or Gradle CLI)
* Android SDK installed
* An Android device or emulator connected to a local Wi-Fi network

### Installation & Build

1. **Clone the repository:**
   ```bash
   git clone [https://github.com/AyushMalve-17/PhoneNAS.git](https://github.com/AyushMalve-17/PhoneNAS.git)
   cd PhoneNAS
   ```

2. **Open in Android Studio:**
   * Launch Android Studio and select **Open an Existing Project**.
   * Navigate to the cloned `PhoneNAS` directory and let Gradle sync the dependencies.

3. **Build and Run:**
   * Connect your Android device via USB (with USB Debugging enabled) or start an emulator.
   * Click **Run** (`Shift + F10`) in Android Studio to install the app.

## Usage

1. Connect both your Android device and client device (PC/laptop/phone) to the **same Wi-Fi network**.
2. Open **PhoneNAS** on your Android device and grant the required storage permissions.
3. Tap **Start Server** on the main screen.
4. Note the local IP address and port displayed on the screen (e.g., `http://192.168.1.x:8080`).
5. Enter that URL into any web browser on your client device to browse, download, or upload files.
6. Tap **Stop Server** when finished to close the connection and stop the background service.

## Permissions Required

* `INTERNET` & `ACCESS_NETWORK_STATE` / `ACCESS_WIFI_STATE` — To host the local HTTP server and retrieve the device's local IP address.
* `READ_EXTERNAL_STORAGE` / `WRITE_EXTERNAL_STORAGE` / `MANAGE_EXTERNAL_STORAGE` — To read and write files on the device's shared storage.
* `FOREGROUND_SERVICE` — To keep the storage server running in the background.

## License

This project is open-source and available under the [MIT License](LICENSE).
````[cite: 1]
PhoneNAS-Java Complete Android Project
======================================

Structure:
- settings.gradle
- build.gradle
- app/build.gradle                                     (NanoHTTPD + Material 3 dependencies)
- app/src/main/AndroidManifest.xml                     (Permissions + Foreground Service)
- app/src/main/res/layout/activity_main.xml            (Material 3 Dark Dashboard UI)
- app/src/main/java/com/example/phonenas/MainActivity.java
- app/src/main/java/com/example/phonenas/StorageServerService.java
- app/src/main/java/com/example/phonenas/JavaStorageServer.java

How to Open & Run:
1. Extract this ZIP into a folder (e.g., PhoneNAS-Java).
2. Open Android Studio -> File -> Open -> select the extracted folder.
3. Let Gradle sync (Android Studio will generate the gradle wrapper automatically if prompted).
4. Connect your physical Android phone via USB with USB Debugging enabled and click Run.
