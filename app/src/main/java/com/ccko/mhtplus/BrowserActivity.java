package com.ccko.mhtplus;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.preference.PreferenceManager;
import android.util.Log;
import android.view.*;
import android.webkit.*;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.*;
import androidx.drawerlayout.widget.DrawerLayout;
import com.google.android.material.navigation.NavigationView;
import com.ccko.mhtplus.core.ocr.PaddleOcrEngine;
import com.ccko.mhtplus.core.ocr.OcrEngine;
import com.ccko.mhtplus.core.translation.LanguageDetector;
import com.ccko.mhtplus.core.translation.OfflineLanguageDetector;
import com.ccko.mhtplus.core.translation.FoxletTranslationEngine;
import com.ccko.mhtplus.core.translation.TranslationCoordinator;
import com.ccko.mhtplus.core.translation.TranslationEngine;
import com.ccko.mhtplus.core.translation.TranslationModelManager;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import org.json.JSONObject;

public class BrowserActivity extends AppCompatActivity {
  // 1. Constants and state
  private static final int STORAGE_PERMISSION_CODE = 1001;
  private static final int REQ_OPEN_MHT = 1;
  private static final int FILE_CHOOSER_REQ = 0x1001;
  // Tracks whether the OCR selection UI is visible
  private boolean isOcrModeActive = false;
  private OcrOverlayView ocrOverlayView; // The new transparent view for drawing the selection box
  // Provider implementations are assembled here; the overlay depends only on interfaces.
  private OcrEngine ocrEngine;
  private LanguageDetector languageDetector;
  private TranslationEngine translationEngine;
  private TranslationModelManager translationModelManager;
  private TranslationCoordinator translationCoordinator;
  private Bitmap webViewBitmap = null;
  private WebView webView;
  private DrawerLayout drawerLayout;
  private NavigationView navigationView;
  private TextView addressTextView; // currently unused
  private View ocrHudView;
  private OcrHudHelper ocrHudHelper;
  private boolean isFullscreen = true;
  private int originalOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
  // Auto-scroll
  // keep for auto-scroll and other timed UI tasks
  private final android.os.Handler uiHandler = new android.os.Handler(android.os.Looper.getMainLooper());
  private final Runnable autoScrollRunnable = this::performAutoScrollTick;
  private final long AUTO_SCROLL_INTERVAL_MS = 50L;
  private static final String PREF_AUTOSCROLL = "pref_autoscroll_speed";
  private int autoScrollSpeed = 0;
  private ValueCallback<Uri[]> filePathCallback;
  private static final String TAG = "BrowserActivity";
  private static final String PREF_FULLSCREEN = "pref_reader_fullscreen";

  public void toggleToolbarVisibility(boolean activate) {
    if (ocrHudView == null)
      return;
    ocrHudView.setVisibility(activate ? View.VISIBLE : View.GONE);
    // If showing it, make sure it's in a usable state
    if (activate && ocrHudHelper != null) {
      // could force it to Full mode every time it opens:
      // ocrHudHelper.resetToFullMode();
    }
  }
  public void toggleOverlayVisibility(boolean activate) {
    if (ocrOverlayView == null || webView == null)
      return;
    if (activate) {
      ocrOverlayView.setVisibility(View.VISIBLE);
      ocrOverlayView.setClickable(true);
      // clear any previous selection state on the overlay
      ocrOverlayView.resetSelectionState(); // implement a small method on the view
      // block webview touches while overlay is active
      webView.setOnTouchListener((v, ev) -> true);
    } else {
      // clear overlay visuals and selection
      ocrOverlayView.resetSelectionState();
      ocrOverlayView.setVisibility(View.GONE);
      ocrOverlayView.setClickable(false);
      // restore webview touch handling
      webView.setOnTouchListener(null);
    }
  }
  // 2. onCreate
  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    isFullscreen = PreferenceManager.getDefaultSharedPreferences(this).getBoolean(PREF_FULLSCREEN, true);
    // 2.1 Edge-to-edge and layout inflation
    // 2.1.1 Edge-to-edge flags and transparent bars
    getWindow().getDecorView().setSystemUiVisibility(
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
    getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
    // 2.1.2 Inflate activity layout
    setContentView(R.layout.activity_browser);
    View root = findViewById(android.R.id.content);
    ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
      if (isFullscreen) {
        // Remove all system bar insets so the content truly expands
        return WindowInsetsCompat.CONSUMED;
      }
      return insets;
    });
    // 2.2 View binding (keep grouped)
    drawerLayout = findViewById(R.id.drawer_layout);
    navigationView = findViewById(R.id.nav_view);
    webView = findViewById(R.id.webview);
    // addressTextView = findViewById(R.id.address_text); // optional
    // patch 1, calling drawer
    if (navigationView != null) {
      navigationView.setNavigationItemSelectedListener(this::onNavItemSelected); // Calls your method on item taps
    }
    // 2.3 Assemble OCR and translation providers (after views exist).
    // All text-processing providers run locally behind provider-independent contracts.
    try {
      ocrEngine = new PaddleOcrEngine(this);
      languageDetector = new OfflineLanguageDetector();
      FoxletTranslationEngine translationAdapter = new FoxletTranslationEngine(this);
      translationEngine = translationAdapter;
      translationModelManager = translationAdapter;
      translationCoordinator = new TranslationCoordinator(languageDetector, translationModelManager, translationEngine);
    } catch (Exception e) {
      Log.w(TAG, "Failed to initialize OCR/translation providers: " + e.getMessage());
      if (ocrEngine != null) {
        ocrEngine.close();
        ocrEngine = null;
      }
      if (translationCoordinator != null) {
        translationCoordinator.close();
        translationCoordinator = null;
      }
    }
    ocrOverlayView = findViewById(R.id.ocr_overlay);
    if (ocrOverlayView != null) {
      ocrOverlayView.setOcrEngine(ocrEngine);
      ocrOverlayView.setTranslationCoordinator(translationCoordinator);
      if (ocrEngine == null || translationCoordinator == null) {
        Log.w(TAG, "OCR or translation provider unavailable; overlay processing is disabled.");
      }
      // Apply saved language preferences to the overlay before the user starts OCR.
      ocrOverlayView.setSourceLanguageTag(getPreferredSourceLanguage());
      ocrOverlayView.setTargetLanguageTag(getPreferredTargetLanguage());
      // Start hidden until OCR mode is explicitly enabled
      ocrOverlayView.setVisibility(View.GONE);
      ocrOverlayView.setClickable(false);
    } else {
      Log.w("BrowserActivity", "ocrOverlayView not found in layout (R.id.ocr_overlay).");
    }
    checkStoragePermission();
    // 2.4 Selection listener wiring (overlay -> activity)
    // 2.4.1 onSelectionFinished: restore WebView touch handling, keep overlay visible
    // 2.4.2 onSelectionCancelled: restore WebView touch handling and delegate overlay hide
    if (ocrOverlayView != null) {
      ocrOverlayView.setSelectionListener(new OcrOverlayView.SelectionListener() {
        @Override
        public void onSelectionFinished() {
          // OCR + translation finished. Restore WebView interaction.
          if (webView != null) {
            webView.setOnTouchListener(null);
            webView.setClickable(true);
          }
          // Keep HUD visible so the user can see translation settings or close the mode
          toggleToolbarVisibility(true);
          Log.d("BrowserActivity", "onSelectionFinished: OCR completed; HUD remains visible.");
        }
        @Override
        public void onSelectionCancelled() {
          // Selection cancelled: restore WebView and hide overlay via activity
          // helper.
          if (webView != null) {
            webView.setOnTouchListener(null);
            webView.setClickable(true);
          }
          toggleToolbarVisibility(true);
          // Use the new focused API to hide overlay (single responsibility)
          try {
            toggleOverlayVisibility(false);
          } catch (Exception e) {
            // Fallback if toggle method not available for some reason
            ocrOverlayView.setVisibility(View.GONE);
            ocrOverlayView.setClickable(false);
          }
          Log.d("BrowserActivity", "onSelectionCancelled: selection cancelled, overlay hidden.");
        }
      });
    }
    // 2.5 Floating HUD setup
    ocrHudView = findViewById(R.id.ocr_hud_card);
    if (ocrHudView != null) {
      ocrHudHelper = new OcrHudHelper(ocrHudView, new OcrHudHelper.HudListener() {
        @Override
        public void onCaptureDraw() {
          if (webView == null || ocrOverlayView == null)
            return;
          if (ocrOverlayView.getVisibility() == View.VISIBLE) {
            // Already visible -> cancel
            ocrOverlayView.clearSelectionBitmap();
            ocrOverlayView.resetSelectionState();
            toggleOverlayVisibility(false);
            return;
          }
          // Start new Draw mode capture
          try {
            ocrOverlayView.resetSelectionState();
            ocrOverlayView.clearSelectionBitmap();
          } catch (Exception ignored) {
          }
          // ADDED: Hide HUD before screenshot
          toggleToolbarVisibility(false);
          // Capture asynchronously and prepare overlay when ready
          captureBitmapAsync(bitmap -> {
            // ADDED: Show HUD again after capture
            toggleToolbarVisibility(true);
            if (bitmap == null) {
              Log.w(TAG, "onCaptureDraw: capture failed or aborted");
              return;
            }
            // Prepare overlay for user selection and show it
            try {
              ocrOverlayView.prepareForSelection(bitmap);
              ocrOverlayView.setClickable(true);
              ocrOverlayView.setFocusable(true);
              toggleOverlayVisibility(true);
            } catch (Exception e) {
              Log.e(TAG, "onCaptureDraw: prepareForSelection failed", e);
            }
          });
        }
        @Override
        public void onCaptureFullPage() {
          if (webView == null || ocrOverlayView == null)
            return;
          if (ocrOverlayView.getVisibility() == View.VISIBLE) {
            // Cancel existing fullpage/session
            ocrOverlayView.resetSelectionState();
            toggleOverlayVisibility(false);
            return;
          }
          // Clear stale selection bitmaps
          try {
            ocrOverlayView.clearSelectionBitmap();
          } catch (Exception ignored) {
          }
          // ADDED: Hide HUD before screenshot
          toggleToolbarVisibility(false);
          // Capture then immediately run full-page OCR once bitmap is available
          captureBitmapAsync(bitmap -> {
            // ADDED: Show HUD again after capture
            toggleToolbarVisibility(true);
            if (bitmap == null) {
              Log.w(TAG, "onCaptureFullPage: capture failed or aborted");
              return;
            }
            try {
              // FIXED: Don't call prepareForSelection for FullPage mode
              // Instead, directly set the bitmap on the overlay
              ocrOverlayView.setSourceBitmap(bitmap);
              // Make overlay visible but NOT interactive (no manual selection)
              ocrOverlayView.setClickable(true); // Allow tap-to-dismiss
              ocrOverlayView.setFocusable(false); // But not focusable
              toggleOverlayVisibility(true);
              // Now trigger full-page OCR processing
              ocrOverlayView.performFullPageOcr();
            } catch (Exception e) {
              Log.e(TAG, "onCaptureFullPage: failed to start fullpage OCR", e);
            }
          });
        }
        @Override
        public void onClose() {
          toggleOverlayVisibility(false);
          ocrHudView.setVisibility(View.GONE);
        }
        @Override
        public void onPickSource() {
          showLanguagePickerDialog(false);
        }
        @Override
        public void onPickTarget() {
          showLanguagePickerDialog(true);
        }
      });
      // Initial state
      ocrHudView.setVisibility(View.GONE);
    }
    // 2.6 nav wiring
    drawerLayout.addDrawerListener(new DrawerLayout.DrawerListener() {
      @Override
      public void onDrawerSlide(View drawerView, float slideOffset) {
      }
      @Override
      public void onDrawerOpened(View drawerView) {
        setupAutoScrollControl();
      }
      @Override
      public void onDrawerClosed(View drawerView) {
      }
      @Override
      public void onDrawerStateChanged(int newState) {
      }
    });
    // 2.7 Preferences, WebView setup, and intent handling (grouped)
    setupWebView();
    handleIncomingIntent(getIntent());
    // 2.8 Update labels once more after setup
    updateSourceLangLabel(getPreferredSourceLanguage(), null);
    updateTargetLangLabel(getPreferredTargetLanguage(), null);
  }
  private void checkStoragePermission() {
    if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
      if (ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.READ_EXTERNAL_STORAGE)) {
        new AlertDialog.Builder(this).setTitle("Storage Permission Needed")
            .setMessage("This app needs access to your photos to display them in your gallery.")
            .setPositiveButton("OK", (dialog, which) -> ActivityCompat.requestPermissions(BrowserActivity.this,
                new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, STORAGE_PERMISSION_CODE))
            .setNegativeButton("Cancel", (dialog, which) -> finish()).create().show();
      } else {
        ActivityCompat.requestPermissions(this, new String[] { Manifest.permission.READ_EXTERNAL_STORAGE }, STORAGE_PERMISSION_CODE);
      }
    }
  }
  // 4. onActivityResult
  @Override
  protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    // Library or picker result
    if (requestCode == REQ_OPEN_MHT && resultCode == RESULT_OK && data != null) {
      // A) From Library: explicit file path
      String path = data.getStringExtra("open_mht_path");
      if (path != null && !path.isEmpty()) {
        File f = new File(path);
        if (f.exists()) {
          loadSavedMht(path, true);
        } else {
          Toast.makeText(this, "Selected file not found", Toast.LENGTH_SHORT).show();
        }
        return;
      }
      // B) From picker: URI in data (The external file selection)
      Uri uri = data.getData();
      if (uri != null) {
        final int takeFlags = data.getFlags() & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        try {
          // Attempt to take persistent permission for the URI
          getContentResolver().takePersistableUriPermission(uri, takeFlags);
        } catch (Exception ignored) {
        }
        // Dedup-aware: copy/dedupe the external URI to the app's internal MHT folder.
        // This returns the internal file path string if successful.
        String resolved = copyUriToAppMht(uri);
        if (resolved != null) {
          // remove the conditional scheme check.
          // Any file that has been successfully saved/deduped (resolved != null)
          // MUST be loaded via loadSavedMht to ensure read-only settings are applied.
          loadSavedMht(resolved, true);
        } else {
          // Fallback for failed copy: attempt to load the raw external URI directly
          try {
            webView.loadUrl(uri.toString());
          } catch (Exception e) {
            Toast.makeText(this, "Unable to open selected file", Toast.LENGTH_SHORT).show();
          }
        }
        return;
      }
    }
    // WebView file chooser result
    if (requestCode == FILE_CHOOSER_REQ) {
      if (filePathCallback == null)
        return;
      Uri[] results = null;
      if (resultCode == RESULT_OK && data != null) {
        Uri dataUri = data.getData();
        if (dataUri != null)
          results = new Uri[] { dataUri };
      }
      filePathCallback.onReceiveValue(results);
      filePathCallback = null;
    }
  }
  // 5. WebView setup
  private void setupWebView() {
    WebSettings settings = webView.getSettings();
    settings.setJavaScriptEnabled(true); // toggle off for read-only loads
    settings.setDomStorageEnabled(true);
    settings.setBuiltInZoomControls(true);
    settings.setDisplayZoomControls(false);
    settings.setLoadWithOverviewMode(true);
    settings.setUseWideViewPort(true);
    settings.setAllowFileAccess(true);
    try {
      settings.setAllowFileAccessFromFileURLs(true);
      settings.setAllowUniversalAccessFromFileURLs(true);
    } catch (Exception ignored) {
    }
    settings.setSupportMultipleWindows(false);
    webView.setWebViewClient(new WebViewClient());
    webView.setWebChromeClient(new WebChromeClient() {
      @Override
      public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
        return false; // block popups
      }
      @Override
      public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> cb, WebChromeClient.FileChooserParams params) {
        BrowserActivity.this.filePathCallback = cb;
        Intent contentSelectionIntent = new Intent(Intent.ACTION_GET_CONTENT);
        contentSelectionIntent.addCategory(Intent.CATEGORY_OPENABLE);
        contentSelectionIntent.setType("*/*");
        Intent[] intentArray;
        try {
          Intent platformIntent = params.createIntent();
          intentArray = new Intent[] { platformIntent };
        } catch (Exception e) {
          intentArray = new Intent[0];
        }
        Intent chooserIntent = new Intent(Intent.ACTION_CHOOSER);
        chooserIntent.putExtra(Intent.EXTRA_INTENT, contentSelectionIntent);
        chooserIntent.putExtra(Intent.EXTRA_TITLE, "MHT+");
        chooserIntent.putExtra(Intent.EXTRA_INITIAL_INTENTS, intentArray);
        startActivityForResult(chooserIntent, FILE_CHOOSER_REQ);
        return true;
      }
    });
  }
  // 6. URL and saved file loading
  private void loadUrl(String url) {
    if (webView == null)
      return;
    webView.post(() -> webView.loadUrl(url));
  }
  private void loadSavedMht(String path, boolean readOnly) {
    if (path == null)
      return;
    // Case A: Handle content:// URIs (external .mht files)
    if (path.startsWith("content://")) {
      Uri uri = Uri.parse(path);
      try (InputStream in = getContentResolver().openInputStream(uri)) {
        // Copy into a temporary file in cache so WebView can load it via file://
        File tempFile = new File(getCacheDir(), "imported.mht");
        try (FileOutputStream out = new FileOutputStream(tempFile)) {
          byte[] buf = new byte[8192];
          int r;
          while ((r = in.read(buf)) > 0)
            out.write(buf, 0, r);
        }
        final String tempUri = Uri.fromFile(tempFile).toString();
        // Continue with normal load flow using the temp file path
        applyReadonlyOrNormalAndLoad(tempUri, readOnly);
      } catch (Exception e) {
        Toast.makeText(this, "Unable to load external MHT", Toast.LENGTH_SHORT).show();
      }
      return;
    }
    // Case B: Normal file path
    File file = new File(path);
    if (!file.exists()) {
      Toast.makeText(this, "Saved file not found: " + path, Toast.LENGTH_SHORT).show();
      return;
    }
    setStatus("Opening: " + file.getName());
    final String fileUri = Uri.fromFile(file).toString();
    applyReadonlyOrNormalAndLoad(fileUri, readOnly);
  }
  private void applyReadonlyOrNormalAndLoad(final String uriToLoad, boolean readOnly) {
    if (webView == null)
      return;
    // --- Configuration based on readOnly flag ---
    if (readOnly) {
      WebSettings s = webView.getSettings();
      // Core read-only settings
      s.setJavaScriptEnabled(false);
      s.setDomStorageEnabled(false);
      s.setLoadsImagesAutomatically(true);
      // Keep scrolling and zoom
      s.setSupportZoom(true);
      s.setBuiltInZoomControls(true);
      s.setDisplayZoomControls(false);
      // Disable risky file access from JS if available
      try {
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
      } catch (Exception ignored) {
      }
      // Block navigation (links, redirects, form submissions)
      webView.setWebViewClient(new WebViewClient() {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
          // Block all navigation attempts in read-only mode
          return true;
        }
        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
          return true;
        }
        @Override
        public void onPageFinished(WebView view, String url) {
          // allow text selection after page finishes loading
          view.setLongClickable(true);
          view.setHapticFeedbackEnabled(true);
        }
      });
      // Block popups / new windows
      webView.setWebChromeClient(new WebChromeClient() {
        @Override
        public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, android.os.Message resultMsg) {
          return false;
        }
      });
      // Allow text selection but prevent context actions that could submit or navigate.
      // We enable long-click/selection.
      webView.setOnLongClickListener(v -> {
        // Let WebView handle selection (return false to allow selection)
        return false;
      });
      webView.setLongClickable(true);
      webView.setHapticFeedbackEnabled(true);
      // Prevent focusable input (forms) from accepting input
      webView.setFocusable(false);
      webView.setFocusableInTouchMode(false);
    } else {
      // Normal interactive mode
      WebSettings s = webView.getSettings();
      s.setJavaScriptEnabled(true);
      s.setDomStorageEnabled(true);
      s.setSupportZoom(true);
      s.setBuiltInZoomControls(true);
      s.setDisplayZoomControls(false);
      webView.setWebViewClient(new WebViewClient());
      webView.setWebChromeClient(new WebChromeClient());
      // Restore ability to focus inputs
      webView.setFocusable(true);
      webView.setFocusableInTouchMode(true);
      webView.setLongClickable(true);
      webView.setHapticFeedbackEnabled(true);
    }
    // Finally, load the requested file URI on the UI thread
    webView.post(() -> {
      try {
        // CRITICAL FIX: The only correct way to load a MHT archive is via loadUrl.
        // The previous catch block contained faulty MHT parsing logic.
        webView.loadUrl(uriToLoad);
      } catch (Exception e) {
        // Simple error reporting if the WebView fundamentally fails to load the URL
        Toast.makeText(BrowserActivity.this, "FATAL: WebView unable to load file URI.", Toast.LENGTH_LONG).show();
        e.printStackTrace();
      }
    });
  }
  // 7. Incoming intents
  private void handleIncomingIntent(Intent incoming) {
    if (incoming == null)
      return;
    // Case A: Open a normal URL
    String openUrlExtra = incoming.getStringExtra("open_url");
    if (openUrlExtra != null && !openUrlExtra.isEmpty()) {
      loadUrl(openUrlExtra);
      return;
    }
    // Case B: Open a saved .mht file path
    String pathExtra = incoming.getStringExtra("open_mht_path");
    boolean readOnlyExtra = incoming.getBooleanExtra("read_only", true);
    if (pathExtra != null && !pathExtra.isEmpty()) {
      loadSavedMht(pathExtra, readOnlyExtra);
      return;
    }
    // Case C: Handle data URI (from picker or external launch)
    Uri data = incoming.getData();
    if (data != null) {
      try {
        if ("file".equalsIgnoreCase(data.getScheme())) {
          // Direct file path -> open file directly
          loadSavedMht(new File(data.getPath()).getAbsolutePath(), true);
        } else {
          // For launch/open intents: open content URIs directly without registering them
          // in the library.
          // loadSavedMht already handles content:// by copying to a temp cache file for
          // WebView.
          loadSavedMht(data.toString(), true);
        }
      } catch (Exception e) {
        Toast.makeText(this, "Intent handling failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
      }
    }
  }
  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    setIntent(intent);
    handleIncomingIntent(intent);
  }
  // 9. Picker import and dedup logic
  private boolean isMhtUri(Uri uri) {
    if (uri == null)
      return false;
    // MIME check
    try {
      String type = getContentResolver().getType(uri);
      if (type != null && type.equalsIgnoreCase("multipart/related"))
        return true;
    } catch (Exception ignored) {
    }
    // Display name extension check
    try (android.database.Cursor c = getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null,
        null)) {
      if (c != null && c.moveToFirst()) {
        String name = c.getString(0);
        if (name != null) {
          String lower = name.toLowerCase(Locale.US);
          return lower.endsWith(".mht") || lower.endsWith(".mhtml");
        }
      }
    } catch (Exception ignored) {
    }
    return false;
  }
  private String registerExternalMht(Uri uri) {
    if (uri == null)
      return null;
    try {
      // Build a stable folder name based on display name
      String displayName = "external";
      try (android.database.Cursor c = getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null,
          null)) {
        if (c != null && c.moveToFirst()) {
          String n = c.getString(0);
          if (n != null && !n.trim().isEmpty())
            displayName = n.replaceAll("[^A-Za-z0-9._-]", "_");
        }
      } catch (Exception ignored) {
      }
      File baseDir = getExternalFilesDir("mht");
      if (baseDir == null)
        baseDir = new File(getFilesDir(), "mht");
      String folder = "link-" + displayName;
      File pageDir = new File(baseDir, folder);
      pageDir.mkdirs();
      // Store uri string as both "uri" and "path" (path may be content://)
      writeMetadata(pageDir, uri.toString(), uri.toString());
      return uri.toString();
    } catch (Exception e) {
      e.printStackTrace();
      return null;
    }
  }
  // If .mht: do not copy; just register metadata and return content URI string. Else: copy and
  // return local path.
  private String copyUriToAppMht(Uri uri) {
    if (uri == null)
      return null;
    try {
      if (isMhtUri(uri)) {
        return registerExternalMht(uri);
      }
      // Get original filename
      String filename = "page.mht";
      try (android.database.Cursor c = getContentResolver().query(uri, new String[] { android.provider.OpenableColumns.DISPLAY_NAME }, null, null,
          null)) {
        if (c != null && c.moveToFirst()) {
          String name = c.getString(0);
          if (name != null && !name.trim().isEmpty()) {
            filename = name;
          }
        }
      } catch (Exception ignored) {
      }
      String host = "imported";
      String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
      String folder = host + "-" + timestamp;
      File baseDir = getExternalFilesDir("mht");
      if (baseDir == null)
        baseDir = new File(getFilesDir(), "mht");
      File pageDir = new File(baseDir, folder);
      pageDir.mkdirs();
      // Use the original filename
      File outFile = new File(pageDir, filename);
      try (InputStream in = getContentResolver().openInputStream(uri); FileOutputStream fos = new FileOutputStream(outFile)) {
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0)
          fos.write(buf, 0, r);
        fos.flush();
      }
      writeMetadata(pageDir, uri.toString(), outFile.getAbsolutePath());
      return outFile.getAbsolutePath();
    } catch (Exception e) {
      e.printStackTrace();
      return null;
    }
  }
  // 10. File IO helpers
  private boolean copyFile(File src, File dst) {
    if (src == null || !src.exists())
      return false;
    try (FileInputStream fis = new FileInputStream(src); FileOutputStream fos = new FileOutputStream(dst)) {
      byte[] buf = new byte[8192];
      int r;
      while ((r = fis.read(buf)) > 0)
        fos.write(buf, 0, r);
      fos.flush();
      return true;
    } catch (Exception e) {
      e.printStackTrace();
      return false;
    }
  }
  private String readFileAsString(File f) {
    if (f == null || !f.exists())
      return null;
    long max = 10 * 1024 * 1024L;
    if (f.length() > max)
      return null;
    try (FileInputStream fis = new FileInputStream(f);
        InputStreamReader isr = new InputStreamReader(fis, "UTF-8");
        BufferedReader br = new BufferedReader(isr)) {
      StringBuilder sb = new StringBuilder();
      char[] buf = new char[4096];
      int r;
      while ((r = br.read(buf)) > 0)
        sb.append(buf, 0, r);
      return sb.toString();
    } catch (Exception e) {
      e.printStackTrace();
      return null;
    }
  }
  // 11. Fullscreen and system bar control
  /**
   * Toggles the visibility of the system bars (Status and Navigation) and controls whether the app content draws edge-to-edge.
   *
   * @param visible True to show system bars (normal mode), False to hide them (fullscreen mode).
   */
  // set true inside onResume to fullscreen and fulse inside onPause to cancel.
  public void setViewerModeEnabled(boolean enabled) {
    setViewerMode(enabled);
  }
  private void setViewerMode(boolean enabled) {
    Window window = getWindow();
    WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(window, window.getDecorView());
    if (enabled) {
      // --- Immersive mode ---
      WindowCompat.setDecorFitsSystemWindows(window, false);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        WindowManager.LayoutParams lp = window.getAttributes();
        lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        window.setAttributes(lp);
      }
      // Transparent bars for immersive feel
      window.setStatusBarColor(Color.TRANSPARENT);
      window.setNavigationBarColor(Color.TRANSPARENT);
      if (controller != null) {
        // Hide both bars
        controller.hide(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
        // Immersive swipe behavior
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
      }
    } else {
      // --- Normal mode: give bars back ---
      WindowCompat.setDecorFitsSystemWindows(window, true);
      int primary = Color.parseColor("#FF000000");
      window.setStatusBarColor(primary);
      window.setNavigationBarColor(primary);
      if (controller != null) {
        controller.show(WindowInsetsCompat.Type.statusBars() | WindowInsetsCompat.Type.navigationBars());
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_BARS_BY_SWIPE);
      }
    }
  }
  private void toggleOrientation() {
    if (getRequestedOrientation() == ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) {
      setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    } else {
      setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
    }
  }
  // 12. floating panel
  // 13. Saving MHT (from URL only)
  private void saveCurrentPageAsMht() {
    if (webView.getUrl() == null) {
      Toast.makeText(this, "Cannot save page: No URL loaded.", Toast.LENGTH_SHORT).show();
      return;
    }
    if (webView.getUrl().startsWith("file://")) {
      Toast.makeText(this, "Saving local files (file://) is not supported.", Toast.LENGTH_SHORT).show();
      return;
    }
    String outPath = getArchiveFileName();
    if (outPath == null) {
      Toast.makeText(this, "Archive dir unavailable.", Toast.LENGTH_SHORT).show();
      return;
    }
    webView.saveWebArchive(outPath, false, value -> {
      if (value != null) {
        File archiveFile = new File(value);
        if (!archiveFile.isAbsolute()) {
          archiveFile = new File(outPath);
        }
        File pageDir = archiveFile.getParentFile();
        try {
          writeMetadata(pageDir, webView.getUrl(), archiveFile.getAbsolutePath());
          Toast.makeText(BrowserActivity.this, "Page saved successfully.", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
          Log.e(TAG, "Archive saved but metadata could not be written", e);
          Toast.makeText(BrowserActivity.this, "Page saved, but it could not be added to the library.", Toast.LENGTH_LONG).show();
        }
      } else {
        File pageDir = new File(outPath).getParentFile();
        if (pageDir != null && pageDir.isDirectory()) {
          pageDir.delete(); // Remove the empty entry created before the save attempt.
        }
        Toast.makeText(BrowserActivity.this, "Failed to save page.", Toast.LENGTH_SHORT).show();
      }
    });
  }
  private String getArchiveFileName() {
    File dir = getArchiveDir();
    if (dir == null)
      return null;
    String title = webView != null && webView.getTitle() != null ? webView.getTitle().trim() : "untitled";
    title = title.replaceAll("[\\\\/:*?\"<>|]", "_");
    if (title.isEmpty()) {
      title = "untitled";
    }
    // Keep directory names below common filesystem component limits.
    if (title.length() > 80) {
      title = title.substring(0, 80).trim();
    }
    String timestamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    File pageDir = new File(dir, title + "_" + timestamp);
    if (!pageDir.exists() && !pageDir.mkdirs()) {
      Toast.makeText(this, "Failed to create archive directory.", Toast.LENGTH_SHORT).show();
      return null;
    }
    return new File(pageDir, "index.mht").getAbsolutePath();
  }
  private File getArchiveDir() {
    // Use the same persistent root that the Library and scanner index.
    File archives = getExternalFilesDir("mht");
    if (archives == null) {
      archives = new File(getFilesDir(), "mht");
    }
    if (!archives.exists() && !archives.mkdirs()) {
      Toast.makeText(this, "Failed to create archive directory.", Toast.LENGTH_SHORT).show();
      return null;
    }
    return archives;
  }
  // 14. Metadata helpers
  private String getMetadataFile(File pageDir) {
    return new File(pageDir, "meta.json").getAbsolutePath();
  }
  private void writeMetadata(File pageDir, String uri, String path) throws Exception {
    JSONObject obj = new JSONObject();
    obj.put("uri", uri);
    obj.put("path", path);
    obj.put("title", webView != null && webView.getTitle() != null ? webView.getTitle() : "Untitled");
    obj.put("timestamp", System.currentTimeMillis());
    try (FileOutputStream fos = new FileOutputStream(getMetadataFile(pageDir)); OutputStreamWriter os = new OutputStreamWriter(fos)) {
      os.write(obj.toString());
    }
  }
  private void setStatus(String s) {
    // optional status UI — currently unused
  }
  private String copyStream(InputStream in, File pageDir) {
    // Legacy helper; commented as "not used" but kept for reference
    if (pageDir == null)
      return null;
    File outFile = new File(pageDir, "index.mht");
    try (FileOutputStream fos = new FileOutputStream(outFile)) {
      byte[] buf = new byte[8192];
      int r;
      while ((r = in.read(buf)) > 0)
        fos.write(buf, 0, r);
      fos.flush();
      try {
        writeMetadata(pageDir, webView != null ? webView.getUrl() : "", outFile.getAbsolutePath());
      } catch (Exception ignored) {
      }
      return outFile.getAbsolutePath();
    } catch (Exception e) {
      e.printStackTrace();
      return null;
    }
  }
  // 15. Menu / Nav handling
  public boolean onNavItemSelected(@NonNull MenuItem item) {
    // 15.1 Close drawer immediately
    if (drawerLayout != null)
      drawerLayout.closeDrawer(GravityCompat.START);
    int id = item.getItemId();
    // 15.2 Open file (MHT / HTML / generic)
    if (id == R.id.nav_open) {
      Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT);
      pick.setType("*/*");
      pick.addCategory(Intent.CATEGORY_OPENABLE);
      String[] mimeTypes = { "multipart/related", "text/html", "application/octet-stream" };
      pick.putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes);
      startActivityForResult(pick, REQ_OPEN_MHT);
      return true;
    }
    // 15.3 Open library
    if (id == R.id.nav_library) {
      Intent i = new Intent(this, LibraryActivity.class);
      startActivityForResult(i, REQ_OPEN_MHT);
      return true;
    }
    // 15.4 Enter OCR / translation mode (use separated responsibilities)
    if (id == R.id.nav_translate_image) {
      // Show overlay and toolbar; overlay handles its own lifecycle
      toggleOverlayVisibility(false);
      toggleToolbarVisibility(true);
      return true;
    }
    // 15.5 Save current page
    if (id == R.id.nav_save) {
      saveCurrentPageAsMht();
      return true;
    }
    // 15.6 Toggle orientation
    if (id == R.id.nav_orientation) {
      toggleOrientation();
      return true;
    }
    // 15.7 Fullscreen toggle
    if (id == R.id.nav_fullscreen) {
      // Toggle system bars and persist state
      isFullscreen = !isFullscreen;
      PreferenceManager.getDefaultSharedPreferences(this).edit().putBoolean(PREF_FULLSCREEN, isFullscreen).apply();
      setViewerMode(isFullscreen);
      item.setChecked(isFullscreen);
      return true;
    }
    // 15.8 Placeholder for future options
    if (id == R.id.nav_more) {
      Toast.makeText(this, "More options not yet implemented.", Toast.LENGTH_SHORT).show();
      return true;
    }
    return false;
  }
  // 16. Language picker

  // 16.1 Display / tag arrays for source (detection + common scripts)
  private static final String[] SOURCE_DISPLAY = { "Auto-detect", "English", "Spanish", "French", "German", "Chinese (Simplified)", "Japanese",
      "Korean", "Persian" };
  private static final String[] SOURCE_TAGS = { "auto", "en", "es", "fr", "de", "zh", "ja", "ko", "fa" };
  // 16.2 Display / tag arrays for target (limited set)
  private static final String[] TARGET_DISPLAY = { "English", "Persian" };
  private static final String[] TARGET_TAGS = { "en", "fa" };

  /** 16.3 Default entry: open target picker (keeps previous behavior) */
  private void showLanguagePickerDialog() {
    showLanguagePickerDialog(true);
  }
  /**
   * 16.4 Main picker: choose source (OCR) or target (translation) language.
   *
   * <p>
   * Behavior summary: - Persists the chosen tag to preferences. - Updates toolbar labels via updateSourceLangLabel/updateTargetLangLabel. - Immediately applies the choice to the overlay via setSourceLanguageTag/setTargetLanguageTag.
   *
   * <p>
   * Parameters: - isTarget: true = edit translation target; false = edit OCR/source override.
   */
  private void showLanguagePickerDialog(boolean isTarget) {
    final String[] display; // 16.4.1 UI strings shown to user
    final String[] tags; // 16.4.2 language tags corresponding to display
    final String title; // 16.4.3 dialog title
    if (isTarget) {
      display = TARGET_DISPLAY;
      tags = TARGET_TAGS;
      title = "Translate target language";
    } else {
      display = SOURCE_DISPLAY;
      tags = SOURCE_TAGS;
      title = "OCR source language";
    }
    // 16.4.4 Determine current selection index from stored preference
    final String currentTag = isTarget ? getPreferredTargetLanguage() : getPreferredSourceLanguage();
    int currentIndex = 0;
    for (int i = 0; i < tags.length; i++) {
      if (tags[i].equals(currentTag)) {
        currentIndex = i;
        break;
      }
    }
    // 16.4.5 Build and show single-choice dialog
    new androidx.appcompat.app.AlertDialog.Builder(this).setTitle(title).setSingleChoiceItems(display, currentIndex, (dialog, which) -> {
      String selectedTag = tags[which];
      String selectedLabel = display[which];
      // 16.4.6 Persist and apply selection
      if (isTarget) {
        setPreferredTargetLanguage(selectedTag);
        updateTargetLangLabel(selectedTag, selectedLabel);
        if (ocrOverlayView != null) {
          ocrOverlayView.setTargetLanguageTag(selectedTag);
        }
      } else {
        setPreferredSourceLanguage(selectedTag);
        updateSourceLangLabel(selectedTag, selectedLabel);
        if (ocrOverlayView != null) {
          ocrOverlayView.setSourceLanguageTag(selectedTag);
        }
      }
      dialog.dismiss();
    }).setNegativeButton("Cancel", null).show();
  }

  /*
   * 16.5 Helper preference methods (examples) If you already have equivalents, keep them; otherwise use these simple implementations. These use the default SharedPreferences and keys "pref_source_lang" / "pref_target_lang".
   */
  private static final String PREF_SOURCE_LANG = "pref_source_lang";
  private static final String PREF_TARGET_LANG = "pref_target_lang";

  private String getPreferredSourceLanguage() {
    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
    return prefs.getString(PREF_SOURCE_LANG, "auto");
  }
  private void setPreferredSourceLanguage(String tag) {
    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
    prefs.edit().putString(PREF_SOURCE_LANG, tag).apply();
  }
  private String getPreferredTargetLanguage() {
    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
    return prefs.getString(PREF_TARGET_LANG, "en");
  }
  private void setPreferredTargetLanguage(String tag) {
    SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
    prefs.edit().putString(PREF_TARGET_LANG, tag).apply();
  }
  /*
   * 16.6 Toolbar label updaters (examples) Keep your existing implementations if present. These are minimal and safe fallbacks.
   */
  private void updateSourceLangLabel(String tag, @Nullable String displayLabel) {
    if (ocrHudView == null)
      return;
    TextView btnSourceLang = ocrHudView.findViewById(R.id.btn_source_lang);
    if (btnSourceLang == null)
      return;
    if (displayLabel != null && !displayLabel.isEmpty()) {
      btnSourceLang.setText(displayLabel);
    } else {
      btnSourceLang.setText(tag.equalsIgnoreCase("auto") ? "AUTO" : tag.toUpperCase(Locale.ROOT));
    }
  }
  private void updateTargetLangLabel(String tag, @Nullable String displayLabel) {
    if (ocrHudView == null)
      return;
    TextView btnTargetLang = ocrHudView.findViewById(R.id.btn_target_lang);
    if (btnTargetLang == null)
      return;
    if (displayLabel != null && !displayLabel.isEmpty()) {
      btnTargetLang.setText(displayLabel);
    } else {
      btnTargetLang.setText(tag.toUpperCase(Locale.ROOT));
    }
  }

  // 17. captureWebViewScreenshotAndShowOverlay
  // 17.1 Purpose: capture the visible WebView content and hand a Bitmap to the overlay for
  // selection.
  // 17.2 Behavior: prefer PixelCopy on API >= O; otherwise use a software draw fallback.
  // 17.3 Side effects: only updates ocrOverlayView (prepareForSelection, clickable/focusable) and
  // webViewBitmap field.
  // ===== New helper: async capture with callback and simple debounce =====
  private interface CaptureCallback {
    void onCaptured(@Nullable Bitmap bmp);
  }

  private volatile boolean captureInProgress = false;

  /**
   * Capture the visible WebView content asynchronously and deliver a Bitmap on the UI thread. Uses PixelCopy on API 26+, falls back to software draw if necessary. Debounces overlapping requests (returns null if a capture is already running).
   */
  private void captureBitmapAsync(@NonNull CaptureCallback cb) {
    if (webView == null) {
      Log.w(TAG, "captureBitmapAsync: webView is null");
      cb.onCaptured(null);
      return;
    }
    if (captureInProgress) {
      Log.w(TAG, "captureBitmapAsync: capture already in progress (debounced)");
      cb.onCaptured(null);
      return;
    }
    captureInProgress = true;
    webView.post(() -> {
      try {
        // toggleToolbarVisibility(false);
        // Defensive: clear stale overlay bitmap if present (non-blocking)
        try {
          if (ocrOverlayView != null)
            ocrOverlayView.clearSelectionBitmap();
        } catch (Exception ignored) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
          final int w = Math.max(1, webView.getWidth());
          final int h = Math.max(1, webView.getHeight());
          final Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
          int[] loc = new int[2];
          webView.getLocationInWindow(loc);
          final Rect srcRect = new Rect(loc[0], loc[1], loc[0] + w, loc[1] + h);
          final HandlerThread handlerThread = new HandlerThread("PixelCopyThread");
          handlerThread.start();
          final Handler handler = new Handler(handlerThread.getLooper());
          try {
            PixelCopy.request(getWindow(), srcRect, bitmap, copyResult -> {
              try {
                handlerThread.quitSafely();
              } catch (Exception ignored) {
              }
              // Ensure result delivered on UI thread
              runOnUiThread(() -> {
                captureInProgress = false;
                if (copyResult == PixelCopy.SUCCESS) {
                  cb.onCaptured(bitmap);
                } else {
                  Log.w(TAG, "PixelCopy failed (" + copyResult + "), using fallback");
                  Bitmap fb = fallbackWebViewBitmap();
                  cb.onCaptured(fb);
                }
              });
            }, handler);
          } catch (IllegalArgumentException e) {
            try {
              handlerThread.quitSafely();
            } catch (Exception ignored) {
            }
            Log.w(TAG, "PixelCopy request exception, using fallback", e);
            Bitmap fb = fallbackWebViewBitmap();
            runOnUiThread(() -> {
              captureInProgress = false;
              cb.onCaptured(fb);
            });
          }
        } else {
          // Older devices: software draw fallback
          Bitmap fb = fallbackWebViewBitmap();
          runOnUiThread(() -> {
            captureInProgress = false;
            cb.onCaptured(fb);
          });
        }
      } catch (Exception e) {
        Log.e(TAG, "captureBitmapAsync exception", e);
        captureInProgress = false;
        runOnUiThread(() -> cb.onCaptured(null));
      }
    });
  }
  /**
   * Simplified wrapper preserving previous name for compatibility. Prepares overlay for selection when bitmap arrives (same behavior as original).
   */
  private void captureWebViewScreenshotAndShowOverlay() {
    captureBitmapAsync(bitmap -> {
      if (bitmap == null) {
        Log.w(TAG, "captureWebViewScreenshotAndShowOverlay: bitmap null");
        return;
      }
      // Deliver bitmap to overlay and enable interaction
      try {
        // If overlay was not obtained earlier, try to find it
        if (ocrOverlayView == null) {
          try {
            ocrOverlayView = findViewById(R.id.ocr_overlay);
          } catch (Exception ignored) {
          }
        }
        if (ocrOverlayView == null) {
          Log.w(TAG, "captureWebViewScreenshotAndShowOverlay: ocrOverlayView null");
          return;
        }
        ocrOverlayView.prepareForSelection(bitmap);
        ocrOverlayView.setClickable(true);
        ocrOverlayView.setFocusable(true);
      } catch (Exception e) {
        Log.e(TAG, "prepareForSelection failed", e);
      }
    });
  }
  // 17.4 Fallback capture: software draw of the WebView into a Bitmap and hand it to the overlay.
  // Keeps hardware acceleration restored after the draw.
  // Software fallback: draw WebView into a Bitmap and return it
  private Bitmap fallbackWebViewBitmap() {
    if (webView == null)
      return null;
    try {
      webView.setLayerType(View.LAYER_TYPE_SOFTWARE, null);
      int w = Math.max(1, webView.getWidth());
      int h = Math.max(1, webView.getHeight());
      Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
      Canvas canvas = new Canvas(bmp);
      webView.draw(canvas);
      return bmp;
    } catch (Exception e) {
      Log.e(TAG, "fallbackWebViewBitmap failed", e);
      return null;
    } finally {
      // Always restore hardware acceleration
      try {
        webView.setLayerType(View.LAYER_TYPE_HARDWARE, null);
      } catch (Exception ignored) {
      }
    }
  }

  // 18. Auto-scroll
  private static final int AUTO_SCROLL_LEVELS = 5; // 0 = off, 1..5 speed
  private int autoScrollLevel = 0; // current level

  private void setupAutoScrollControl() {
    if (navigationView == null)
      return;
    MenuItem autoItem = navigationView.getMenu().findItem(R.id.nav_autoscroll);
    if (autoItem == null || autoItem.getActionView() == null)
      return;
    View actionView = autoItem.getActionView();
    TextView label = actionView.findViewById(R.id.autoscroll_label);
    ImageButton btnMinus = actionView.findViewById(R.id.btn_autoscroll_minus);
    ImageButton btnPlus = actionView.findViewById(R.id.btn_autoscroll_plus);
    if (label == null || btnMinus == null || btnPlus == null)
      return;
    final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
    autoScrollLevel = prefs.getInt(PREF_AUTOSCROLL, 0);
    updateAutoScrollLabel(label);
    updateAutoScrollSpeed();
    // Minus button
    btnMinus.setOnClickListener(v -> {
      if (autoScrollLevel > 0) {
        autoScrollLevel--;
        prefs.edit().putInt(PREF_AUTOSCROLL, autoScrollLevel).apply();
        updateAutoScrollLabel(label);
        updateAutoScrollSpeed();
        if (autoScrollLevel > 0)
          startAutoScroll();
        else
          stopAutoScroll();
      }
    });
    // Plus button
    btnPlus.setOnClickListener(v -> {
      if (autoScrollLevel < AUTO_SCROLL_LEVELS) {
        autoScrollLevel++;
        prefs.edit().putInt(PREF_AUTOSCROLL, autoScrollLevel).apply();
        updateAutoScrollLabel(label);
        updateAutoScrollSpeed();
        if (autoScrollLevel > 0)
          startAutoScroll();
        else
          stopAutoScroll();
      }
    });
  }
  // Updates the label text
  private void updateAutoScrollLabel(TextView label) {
    label.setText(String.valueOf(autoScrollLevel));
  }
  // Maps level (0–5) to pixels per tick (similar to previous logic)
  private void updateAutoScrollSpeed() {
    if (autoScrollLevel <= 0) {
      autoScrollSpeed = 0;
    } else {
      int maxPixelsPerTick = 50; // same as original
      autoScrollSpeed = Math.max(1, (autoScrollLevel * maxPixelsPerTick) / AUTO_SCROLL_LEVELS);
    }
  }
  private void performAutoScrollTick() {
    try {
      if (webView == null)
        return;
      if (autoScrollSpeed <= 0) {
        stopAutoScroll();
        return;
      }
      final int dy = autoScrollSpeed;
      webView.post(() -> webView.scrollBy(0, dy));
      uiHandler.postDelayed(autoScrollRunnable, AUTO_SCROLL_INTERVAL_MS);
    } catch (Exception ignored) {
    }
  }
  private void startAutoScroll() {
    cancelAutoScroll();
    if (autoScrollSpeed <= 0)
      return;
    uiHandler.postDelayed(autoScrollRunnable, AUTO_SCROLL_INTERVAL_MS);
  }
  private void stopAutoScroll() {
    uiHandler.removeCallbacks(autoScrollRunnable);
  }
  private void cancelAutoScroll() {
    stopAutoScroll();
  }
  // 3. Lifecycle
  @Override
  protected void onResume() {
    super.onResume();
    if (webView != null)
      webView.onResume();
    setViewerMode(isFullscreen);
  }
  @Override
  protected void onPause() {
    if (webView != null)
      webView.onPause();
    try {
      if (uiHandler != null) {
        uiHandler.removeCallbacksAndMessages(null);
      }
    } catch (Exception ignored) {
    }
    stopAutoScroll();
    super.onPause();
  }
  @Override
  protected void onDestroy() {
    // 1) Tear down overlay translation resources first
    try {
      if (ocrOverlayView != null) {
        ocrOverlayView.closeTranslationResources();
      }
    } catch (Exception ignored) {
    }
    // 2) Close OCR provider resources.
    try {
      if (ocrEngine != null) {
        ocrEngine.close();
        ocrEngine = null;
      }
    } catch (Exception ignored) {
    }
    if (ocrOverlayView == null && translationCoordinator != null) {
      translationCoordinator.close();
    }
    translationCoordinator = null;
    languageDetector = null;
    translationEngine = null;
    translationModelManager = null;
    // 3) Cancel any pending UI handler callbacks (auto-scroll etc.)
    try {
      if (uiHandler != null) {
        uiHandler.removeCallbacksAndMessages(null);
      }
    } catch (Exception ignored) {
    }
    // 5) Safely destroy the WebView (stop loading / clear clients first)
    try {
      if (webView != null) {
        webView.stopLoading();
        webView.setWebChromeClient(null);
        webView.setWebViewClient(null);
        webView.removeAllViews();
        webView.clearHistory();
        webView.destroy();
        webView = null;
      }
    } catch (Exception ignored) {
    }
    // 6) Other UI references
    try {
      if (ocrOverlayView != null) {
        ocrOverlayView.setOcrEngine(null);
        ocrOverlayView.setTranslationCoordinator(null);
        ocrOverlayView = null;
      }
    } catch (Exception ignored) {
    }
    super.onDestroy();
  }
}
