package com.ccko.mhtplus;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONObject;
/** Consolidated LibraryItem. Replaces both LibraryEntry and the old LibraryItem. */
public class LibraryItem {
  // Fields from old LibraryEntry
  public final String folderName;
  public final String title;
  public final String url;
  public final long timestamp;
  public final String savedPath;
  // Fields from old LibraryItem
  public final File dir;
  public final boolean isPage;

  public LibraryItem(File dir, String folderName, String title, String url, long timestamp,
    String savedPath, boolean isPage) {
    this.dir = dir;
    this.folderName = folderName;
    this.title = title;
    this.url = url;
    this.timestamp = timestamp;
    this.savedPath = savedPath;
    this.isPage = isPage;
  }
  /**
   * Factory method to create a LibraryItem from a directory. Parses meta.json if it exists, otherwise defaults to folder behavior.
   */
  public static LibraryItem fromDir(File dir) {
    File metaFile = new File(dir, "meta.json");
    if (metaFile.exists()) {
      try {
        // Read file bytes and convert to String (Requires API 26+)
        String jsonStr = new String(Files.readAllBytes(metaFile.toPath()), StandardCharsets.UTF_8);
        JSONObject json = new JSONObject(jsonStr);
        // Mapping JSON keys to fields
        String title = json.optString("title", dir.getName());
        String uri = json.optString("uri", ""); // Note: key is 'uri' in your metadata
        long ts = json.optLong("timestamp", dir.lastModified());
        String savedPath = json.optString("path", new File(dir, "page.mht").getAbsolutePath());
        return new LibraryItem(dir, dir.getName(), title, uri, ts, savedPath, true);
      } catch (Exception e) {
        e.printStackTrace();
        // Return default state if JSON is malformed
        return new LibraryItem(dir, dir.getName(), dir.getName(), "", dir.lastModified(), "",
          false);
      }
    } else {
      // No metadata: standard folder fallback
      return new LibraryItem(dir, dir.getName(), dir.getName(), "", dir.lastModified(), "", false);
    }
  }
}
