package com.ccko.mhtplus;

import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.view.ActionMode;
import androidx.appcompat.widget.Toolbar;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import java.io.File;
import java.util.List;
import java.util.Set;
public class LibraryActivity extends AppCompatActivity
  implements LibraryAdapter.LibraryEventListener, MhtScanner.ScanListener {
  private static final int REQUEST_MANAGE_STORAGE = 1001;
  private Toolbar toolbar;
  private RecyclerView rvLibrary;
  private SwipeRefreshLayout swipeRefresh;
  private EditText etSearch;
  private Button btnGo;
  private FloatingActionButton fabToggle;
  private TextView tvEmpty;
  private TextView tvScanProgress;
  private File baseDir;
  private File currentDir;
  private LibraryAdapter adapter;
  private LibraryManager libraryManager;
  private ActionMode actionMode;
  private MhtScanner mhtScanner;
  private boolean isGridView = false;
  private String sortType = "name_asc";
  private boolean isScanning = false;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    supportRequestWindowFeature(Window.FEATURE_ACTION_MODE_OVERLAY);
    super.onCreate(savedInstanceState);
    setContentView(R.layout.activity_library);
    initViews();
    setupLogic();
    refreshData();
  }
  private void initViews() {
    toolbar = findViewById(R.id.library_toolbar);
    rvLibrary = findViewById(R.id.rv_library);
    swipeRefresh = findViewById(R.id.swipe_refresh);
    etSearch = findViewById(R.id.et_search);
    btnGo = findViewById(R.id.btn_search_go);
    fabToggle = findViewById(R.id.fab_toggle_view);
    tvEmpty = findViewById(R.id.tv_empty);
    tvScanProgress = findViewById(R.id.tv_scan_progress); // Add this TextView to your layout
    if (toolbar != null) {
      // AppCompat owns the menu through onCreateOptionsMenu; do not inflate it twice.
      setSupportActionBar(toolbar);
      toolbar.setNavigationOnClickListener(v -> onBackPressed());
    }
    // int layoutId = isGridView ? R.layout.item_photo_grid :
    // R.layout.item_photo_list;
    rvLibrary.setLayoutManager(new LinearLayoutManager(this));
    adapter = new LibraryAdapter(this);
    rvLibrary.setAdapter(adapter);
    // Modify swipe refresh to handle scanning
    swipeRefresh.setOnRefreshListener(() -> {
      if (!isScanning) {
        refreshData();
      }
    });
    fabToggle.setOnClickListener(v -> toggleViewMode());
    btnGo.setOnClickListener(v -> loadUrl(etSearch.getText().toString().trim()));
    etSearch.setOnEditorActionListener((v, actionId, event) -> {
      if (actionId == EditorInfo.IME_ACTION_GO) {
        loadUrl(v.getText().toString().trim());
        return true;
      }
      return false;
    });
    // Initially hide scan progress
    tvScanProgress.setVisibility(View.GONE);
  }
  private void setupLogic() {
    libraryManager = new LibraryManager(this);
    baseDir = getExternalFilesDir("mht");
    if (baseDir == null)
      baseDir = new File(getFilesDir(), "mht");
    if (!baseDir.exists())
      baseDir.mkdirs();
    currentDir = baseDir;
    mhtScanner = new MhtScanner(this);
  }
  private void refreshData() {
    swipeRefresh.setRefreshing(false);
    List<LibraryItem> items = libraryManager.loadItems(currentDir);
    sortItems(items);
    adapter.updateItems(items);
    tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    if (getSupportActionBar() != null) {
      getSupportActionBar().setTitle(currentDir.equals(baseDir) ? "Library" : currentDir.getName());
      getSupportActionBar().setDisplayHomeAsUpEnabled(!currentDir.equals(baseDir));
    }
  }
  private void startDeviceScan() {
    if (mhtScanner.isScanning()) {
      Toast.makeText(this, "Scan already in progress", Toast.LENGTH_SHORT).show();
      swipeRefresh.setRefreshing(false);
      return;
    }
    // Check for MANAGE_EXTERNAL_STORAGE permission
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      if (!Environment.isExternalStorageManager()) {
        // Show permission dialo
        showManageStoragePermissionDialog();
        swipeRefresh.setRefreshing(false);
        return;
      }
    }
    // Start scanning
    isScanning = true;
    tvScanProgress.setVisibility(View.VISIBLE);
    tvScanProgress.setText("Scanning device for MHT files...");
    swipeRefresh.setEnabled(false); // Disable while scanning
    mhtScanner.startScan(this);
  }
  private void showManageStoragePermissionDialog() {
    new AlertDialog.Builder(this)
      .setTitle("Storage Access")
      .setMessage(
        "Toggle Storage access permission."
          + "Settings/Apps/permission/file and media/ allow Management of all files.")
      .setPositiveButton("Allow", (dialog, which) -> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
          try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + getPackageName()));
            startActivityForResult(intent, REQUEST_MANAGE_STORAGE);
          } catch (Exception e) {
            Intent intent = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
            startActivityForResult(intent, REQUEST_MANAGE_STORAGE);
          }
        }
      })
      .setNegativeButton("Cancel", null)
      .show();
  }
  @Override
  protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);
    if (requestCode == REQUEST_MANAGE_STORAGE) {
      // Check permission again and start scan if granted
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        if (Environment.isExternalStorageManager()) {
          startDeviceScan();
        } else {
          Toast
            .makeText(this, "Permission denied. Cannot scan device files.", Toast.LENGTH_SHORT)
            .show();
        }
      }
    }
  }
  // Implement MhtScanner.ScanListener methods
  @Override
  public void onScanProgress(int scanned, int indexed, String currentFile) {
    runOnUiThread(() -> {
      String progressText = String
        .format(
          "Scanned: %d | Found: %d\n%s",
          scanned,
          indexed,
          currentFile.length() > 50 ? "..." + currentFile.substring(currentFile.length() - 50)
            : currentFile);
      tvScanProgress.setText(progressText);
    });
  }
  @Override
  public void onScanComplete(int scanned, int indexed) {
    runOnUiThread(() -> {
      isScanning = false;
      tvScanProgress.setVisibility(View.GONE);
      swipeRefresh.setEnabled(true);
      swipeRefresh.setRefreshing(false);
      // Show results
      String message = String
        .format("Scan complete!\nScanned: %d files\nIndexed: %d MHT files", scanned, indexed);
      Toast.makeText(this, message, Toast.LENGTH_LONG).show();
      // Refresh library to show new entries
      refreshData();
    });
  }
  @Override
  public void onScanError(String error) {
    runOnUiThread(() -> {
      isScanning = false;
      tvScanProgress.setVisibility(View.GONE);
      swipeRefresh.setEnabled(true);
      swipeRefresh.setRefreshing(false);
      Toast.makeText(this, "Scan error: " + error, Toast.LENGTH_LONG).show();
    });
  }
  @Override
  public void onBackPressed() {
    if (mhtScanner.isScanning()) {
      mhtScanner.stopScan();
      isScanning = false;
      tvScanProgress.setVisibility(View.GONE);
      swipeRefresh.setEnabled(true);
      super.onBackPressed();
    } else {
      super.onBackPressed();
    }
  }
  // -------------
  @Override
  public void onItemClick(LibraryItem item) {
    if (item.isPage) {
      Intent intent = new Intent(this, BrowserActivity.class);
      intent.putExtra("open_mht_path", item.savedPath);
      intent.putExtra("read_only", true);
      startActivity(intent);
      // finish(); <-- you mean i should finish here?
    } else {
      currentDir = item.dir;
      refreshData();
    }
  }
  @Override
  public void onSelectionChanged(int count) {
    if (count > 0) {
      if (actionMode == null) {
        actionMode = startSupportActionMode(actionModeCallback);
      }
      actionMode.setTitle(count + " selected");
      actionMode.invalidate(); // Refresh menu (rename visibility)
    } else if (actionMode != null) {
      actionMode.finish();
    }
  }
  private void sortItems(List<LibraryItem> items) {
    items.sort((a, b) -> {
      if (a.isPage != b.isPage)
        return a.isPage ? 1 : -1;
      switch (sortType) {
        default:
          return a.title.compareToIgnoreCase(b.title);
        case "name_desc":
          return b.title.compareToIgnoreCase(a.title);
        case "date_old":
          return Long.compare(a.timestamp, b.timestamp);
        case "date_new":
          return Long.compare(b.timestamp, a.timestamp); // date_new
      }
    });
  }

  private final ActionMode.Callback actionModeCallback = new ActionMode.Callback() {
    @Override
    public boolean onCreateActionMode(ActionMode mode, Menu menu) {
      mode.getMenuInflater().inflate(R.menu.library_context_menu, menu);
      return true;
    }
    @Override
    public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
      Set<File> selected = adapter.getSelectedDirectories();
      menu.findItem(R.id.action_rename).setVisible(selected.size() == 1);
      return true;
    }
    @Override
    public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
      if (item.getItemId() == R.id.action_delete) {
        deleteSelected();
        return true;
      } else if (item.getItemId() == R.id.action_rename) {
        renameSelected();
        return true;
      }
      return false;
    }
    @Override
    public void onDestroyActionMode(ActionMode mode) {
      adapter.exitSelectionMode();
      actionMode = null;
    }
  };

  private void deleteSelected() {
    new AlertDialog.Builder(this)
      .setTitle("Delete")
      .setMessage("Delete selected items?")
      .setPositiveButton("Delete", (d, w) -> {
        Set<File> selected = adapter.getSelectedDirectories();
        for (File f : selected) {
          libraryManager.deleteRecursively(f);
        }
        refreshData();
        if (actionMode != null)
          actionMode.finish();
      })
      .setNegativeButton("Cancel", null)
      .show();
  }
  private void renameSelected() {
    Set<File> selected = adapter.getSelectedDirectories();
    if (selected.isEmpty())
      return;
    File oldDir = selected.iterator().next();
    // Simple search to find the item for current title
    LibraryItem target = null;
    for (LibraryItem li : libraryManager.loadItems(currentDir)) {
      if (li.dir.equals(oldDir)) {
        target = li;
        break;
      }
    }
    if (target == null)
      return;
    AlertDialog.Builder builder = new AlertDialog.Builder(this);
    View view = LayoutInflater.from(this).inflate(R.layout.dialog_new_folder, null);
    EditText et = view.findViewById(R.id.et_folder_name);
    et.setText(target.title);
    final LibraryItem finalTarget = target;
    builder.setView(view).setPositiveButton("Rename", (d, w) -> {
      String newName = et.getText().toString().trim();
      if (!newName.isEmpty() && libraryManager.renameEntry(finalTarget, newName)) {
        refreshData();
        if (actionMode != null)
          actionMode.finish();
      } else {
        Toast.makeText(this, "Rename failed", Toast.LENGTH_SHORT).show();
      }
    }).setNegativeButton("Cancel", null).show();
  }
  @Override
  public boolean onCreateOptionsMenu(Menu menu) {
    getMenuInflater().inflate(R.menu.library_menu, menu); // Add items: new_folder, sort_name_asc, sort_date_new, etc. (radio group)
    return true;
  }
  @Override
  public boolean onOptionsItemSelected(MenuItem item) {
    if (item.getItemId() == R.id.menu_new_folder) {
      showNewFolderDialog();
      return true;
    } else if (item.getItemId() == R.id.menu_refresh_picker) {
      if (currentDir.equals(baseDir) && !isScanning) {
        // In root directory, trigger scan
        startDeviceScan();
      }
      return true;
    } else if (item.getGroupId() == R.id.group_sort) {
      item.setChecked(true);
      if (item.getItemId() == R.id.sort_name_asc) {
        sortType = "name_asc";
      } else if (item.getItemId() == R.id.sort_name_desc) {
        sortType = "name_desc";
      } else if (item.getItemId() == R.id.sort_date_new) {
        sortType = "date_new";
      } else if (item.getItemId() == R.id.sort_date_old) {
        sortType = "date_old";
      }
      List<LibraryItem> items = libraryManager.loadItems(currentDir);
      sortItems(items);
      adapter.updateItems(items);
      return true;
    }
    return super.onOptionsItemSelected(item);
  }
  private void showNewFolderDialog() {
    AlertDialog.Builder builder = new AlertDialog.Builder(this);
    View view = LayoutInflater.from(this).inflate(R.layout.dialog_new_folder, null);
    EditText et = view.findViewById(R.id.et_folder_name);
    builder.setView(view).setPositiveButton("Create", (d, w) -> {
      String name = et.getText().toString().trim();
      if (!name.isEmpty()) {
        File newFolder = new File(currentDir, name);
        if (newFolder.mkdirs()) {
          List<LibraryItem> items = libraryManager.loadItems(currentDir);
          sortItems(items);
          adapter.updateItems(items);
        } else {
          Toast.makeText(this, "Failed to create folder", Toast.LENGTH_SHORT).show();
        }
      }
    }).setNegativeButton("Cancel", null).show();
  }
  // Full signature: private void toggleViewMode() { ... }
  private void toggleViewMode() {
    isGridView = !isGridView;
    // 1. Update LayoutManager
    rvLibrary
      .setLayoutManager(
        isGridView ? new GridLayoutManager(this, 4) : new LinearLayoutManager(this));
    // 2. Update FAB Icon
    fabToggle.setImageResource(isGridView ? R.drawable.ic_menu_list : R.drawable.ic_menu_grid);
    // 3. IMPORTANT: Tell adapter to use different XMLs
    if (adapter != null) {
      adapter.setGridView(isGridView);
    }
  }
  private void loadUrl(String input) {
    if (input.isEmpty())
      return;
    String url = input.startsWith("http") ? input : "https://" + input;
    Intent intent = new Intent(this, BrowserActivity.class);
    intent.putExtra("open_url", url);
    startActivity(intent);
    etSearch.setText("");
  }
}
