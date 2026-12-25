package com.ccko.mhtplus;

import android.content.Context;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
public class LibraryManager {
  private static final String TAG = "LibraryManager";
  private final File baseDir;

  public LibraryManager(Context context) {
    this.baseDir = context.getExternalFilesDir(null);
  }
  public List<LibraryItem> loadItems(File directory) {
    List<LibraryItem> list = new ArrayList<>();
    if (directory == null || !directory.exists())
      return list;
    File[] files = directory.listFiles();
    if (files != null) {
      for (File f : files) {
        if (f.isDirectory()) {
          list.add(LibraryItem.fromDir(f));
        }
      }
    }
    // Default sort: Newest first
    list.sort((a, b) -> Long.compare(b.timestamp, a.timestamp));
    return list;
  }
  public boolean renameEntry(LibraryItem entry, String newBaseName) {
    try {
      if (entry == null || entry.dir == null || newBaseName == null) {
        return false;
      }
      String displayName = newBaseName.trim();
      if (displayName.isEmpty() || displayName.contains(File.separator)) {
        return false;
      }
      File oldDir = entry.dir;
      // A page directory is a container for meta.json and must not inherit the
      // source archive's .mht/.mhtml suffix when the user types it in the title.
      String directoryName = entry.isPage ? stripMhtmlExtension(displayName) : displayName;
      if (directoryName.isEmpty() || ".".equals(directoryName) || "..".equals(directoryName)) {
        return false;
      }
      File newDir = new File(oldDir.getParent(), directoryName);
      if (newDir.getAbsolutePath().equals(oldDir.getAbsolutePath())) {
        // The metadata folder may already have the normalized name while the display title
        // still includes its archive extension. Treat this as a metadata-only rename.
        if (!entry.isPage) {
          return true;
        }
        return updateMetadata(oldDir, displayName, entry.url, entry.savedPath);
      }
      if (newDir.exists()) {
        return false;
      }
      if (oldDir.exists() && oldDir.renameTo(newDir)) {
        // Plain folders have no page metadata; renaming them must not convert them into pages.
        if (!entry.isPage) {
          return true;
        }
        // The savedPath points to the original .mht/.mhtml file outside this
        // metadata directory. Preserve that file path and only update the title.
        String updatedPath = entry.savedPath;
        String oldPrefix = oldDir.getAbsolutePath() + File.separator;
        if (updatedPath != null && updatedPath.startsWith(oldPrefix)) {
          updatedPath = newDir.getAbsolutePath()
            + updatedPath.substring(oldDir.getAbsolutePath().length());
        }
        if (updateMetadata(newDir, displayName, entry.url, updatedPath)) {
          return true;
        }
        // Roll back the directory rename if the page metadata cannot be updated.
        newDir.renameTo(oldDir);
        return false;
      }
      return false;
    } catch (Exception e) {
      Log.e(TAG, "Rename failed", e);
      return false;
    }
  }
  private String stripMhtmlExtension(String name) {
    String lower = name.toLowerCase(java.util.Locale.ROOT);
    if (lower.endsWith(".mhtml")) {
      return name.substring(0, name.length() - 6).trim();
    }
    if (lower.endsWith(".mht")) {
      return name.substring(0, name.length() - 4).trim();
    }
    return name;
  }
  private boolean updateMetadata(File dir, String title, String url, String path) {
    try {
      File meta = new File(dir, "meta.json");
      JSONObject jo = new JSONObject();
      jo.put("title", title != null && !title.trim().isEmpty() ? title : dir.getName());
      jo.put("path", path != null ? path : "");
      jo.put("uri", url != null ? url : "");
      jo.put("timestamp", System.currentTimeMillis());
      try (FileOutputStream fos = new FileOutputStream(meta);
        OutputStreamWriter os = new OutputStreamWriter(fos)) {
        os.write(jo.toString());
      }
      return true;
    } catch (Exception e) {
      Log.e(TAG, "Failed to write metadata", e);
      return false;
    }
  }
  public void deleteRecursively(File f) {
    if (f == null || !f.exists())
      return;
    if (f.isDirectory()) {
      File[] subs = f.listFiles();
      if (subs != null) {
        for (File s : subs)
          deleteRecursively(s);
      }
    }
    f.delete();
  }
}
