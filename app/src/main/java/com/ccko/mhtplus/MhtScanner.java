package com.ccko.mhtplus;

import android.content.Context;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONObject;
public class MhtScanner {
  private static final String TAG = "MhtScanner";
  private final Context context;
  private final File baseDir;
  private final Handler mainHandler;
  private volatile boolean isScanning = false;
  private volatile boolean shouldStop = false;
  private int totalScanned = 0;
  private int totalIndexed = 0;
  // Absolute source paths already represented by a page entry in the library.
  private final Set<String> indexedSourcePaths = new HashSet<>();

  public interface ScanListener {
    void onScanProgress(int scanned, int indexed, String currentFile);

    void onScanComplete(int scanned, int indexed);

    void onScanError(String error);
  }

  public MhtScanner(Context context) {
    this.context = context.getApplicationContext();
    File archiveRoot = context.getExternalFilesDir("mht");
    this.baseDir = archiveRoot != null ? archiveRoot : new File(context.getFilesDir(), "mht");
    if (!baseDir.exists()) {
      baseDir.mkdirs();
    }
    this.mainHandler = new Handler(Looper.getMainLooper());
  }
  public boolean isScanning() {
    return isScanning;
  }
  public void stopScan() {
    shouldStop = true;
  }
  public synchronized void startScan(ScanListener listener) {
    if (isScanning) {
      mainHandler.post(() -> listener.onScanError("Scan already in progress"));
      return;
    }
    // Set the flag before starting the worker so two immediate calls cannot launch two scans.
    isScanning = true;
    shouldStop = false;
    new Thread(() -> {
      totalScanned = 0;
      totalIndexed = 0;
      try {
        // Load metadata first so a renamed library entry remains associated with its
        // original archive file and is not re-indexed under the old filename.
        indexedSourcePaths.clear();
        loadIndexedSourcePaths(baseDir);
        // Get root directories to scan
        File[] storageRoots = getStorageRoots();
        for (File root : storageRoots) {
          if (shouldStop)
            break;
          scanRecursive(root, listener);
        }
        if (!shouldStop) {
          mainHandler.post(() -> listener.onScanComplete(totalScanned, totalIndexed));
        }
      } catch (Exception e) {
        Log.e(TAG, "Scan error", e);
        mainHandler.post(() -> listener.onScanError(e.getMessage()));
      } finally {
        shouldStop = false;
        isScanning = false;
      }
    }).start();
  }
  private File[] getStorageRoots() {
    Set<File> roots = new HashSet<>();
    // 1. Primary Internal Storage
    roots.add(Environment.getExternalStorageDirectory());
    File[] externalDirs = context.getExternalFilesDirs(null);
    if (externalDirs != null) {
      for (File f : externalDirs) {
        if (f == null)
          continue;
        String path = f.getAbsolutePath();
        if (path.contains("/Android/data/")) {
          String rootPath = path.split("/Android/data/")[0];
          File root = new File(rootPath);
          if (root.exists() && root.canRead()) {
            roots.add(root);
          }
        }
      }
    }
    return roots.toArray(new File[0]);
  }
  private void scanRecursive(File dir, ScanListener listener) {
    if (shouldStop || dir == null || !dir.exists() || !dir.canRead()) {
      return;
    }
    // Skip system directories and hidden folders
    String dirName = dir.getName().toLowerCase();
    if (dirName.startsWith(".") || dirName.equals("android") || dirName.equals("lost+found")
      || dirName.contains("cache") || dirName.contains("temp")) {
      return;
    }
    File[] files = dir.listFiles();
    if (files == null)
      return;
    for (File file : files) {
      if (shouldStop)
        break;
      if (file.isDirectory()) {
        scanRecursive(file, listener);
      } else {
        checkAndIndexFile(file, listener);
      }
    }
  }
  private void checkAndIndexFile(File file, ScanListener listener) {
    totalScanned++;
    String name = file.getName().toLowerCase();
    if (!name.endsWith(".mht") && !name.endsWith(".mhtml"))
      return;
    String sourcePath = canonicalPath(file);
    if (indexedSourcePaths.contains(sourcePath)) {
      return;
    }
    if (totalScanned % 50 == 0) {
      mainHandler
        .post(() -> listener.onScanProgress(totalScanned, totalIndexed, file.getAbsolutePath()));
    }
    // Use the file name as the folder name (sanitized)
    String folderName = sanitizeFolderName(removeExtension(file.getName()));
    File targetFolder = new File(baseDir, folderName);
    if (targetFolder.exists()) {
      if (new File(targetFolder, "meta.json").exists())
        return;
    }
    if (!targetFolder.exists() && !targetFolder.mkdirs())
      return;
    try {
      JSONObject meta = new JSONObject();
      // TITLE: Just the filename
      meta.put("title", file.getName());
      // PATH: The absolute path on disk (e.g., /storage/8455-1EEB/Movie/...)
      meta.put("path", file.getAbsolutePath());
      // URI: file:// format for the browser
      meta.put("uri", "file://" + file.getAbsolutePath());
      meta.put("timestamp", file.lastModified());
      File metaFile = new File(targetFolder, "meta.json");
      try (FileOutputStream fos = new FileOutputStream(metaFile);
        OutputStreamWriter osw = new OutputStreamWriter(fos)) {
        osw.write(meta.toString());
      }
      indexedSourcePaths.add(sourcePath);
      totalIndexed++;
      mainHandler
        .post(() -> listener.onScanProgress(totalScanned, totalIndexed, file.getAbsolutePath()));
    } catch (Exception e) {
      Log.e(TAG, "Indexing failed", e);
    }
  }
  /** Recursively reads existing page metadata and records the original file paths. */
  private void loadIndexedSourcePaths(File directory) {
    if (directory == null || !directory.exists() || !directory.isDirectory()) {
      return;
    }
    File[] children = directory.listFiles();
    if (children == null) {
      return;
    }
    for (File child : children) {
      if (child.isDirectory()) {
        loadIndexedSourcePaths(child);
      } else if ("meta.json".equalsIgnoreCase(child.getName())) {
        try {
          String json = new String(Files.readAllBytes(child.toPath()), StandardCharsets.UTF_8);
          JSONObject metadata = new JSONObject(json);
          String path = metadata.optString("path", "");
          if (!path.trim().isEmpty()) {
            indexedSourcePaths.add(canonicalPath(new File(path)));
          }
        } catch (Exception error) {
          Log.w(TAG, "Could not read library metadata: " + child.getAbsolutePath(), error);
        }
      }
    }
  }
  private String canonicalPath(File file) {
    try {
      return file.getCanonicalPath();
    } catch (Exception ignored) {
      return file.getAbsolutePath();
    }
  }
  private String removeExtension(String filename) {
    int lastDot = filename.lastIndexOf('.');
    if (lastDot > 0) {
      return filename.substring(0, lastDot);
    }
    return filename;
  }
  private String sanitizeFolderName(String name) {
    // Replace invalid characters with underscore
    return name
      .replaceAll("[\\\\/:*?\"<>|]", "_")
      .replaceAll("\\s+", " ") // Collapse multiple spaces
      .trim();
  }
  private void deleteRecursive(File file) {
    if (file.isDirectory()) {
      File[] children = file.listFiles();
      if (children != null) {
        for (File child : children) {
          deleteRecursive(child);
        }
      }
    }
    file.delete();
  }
}
