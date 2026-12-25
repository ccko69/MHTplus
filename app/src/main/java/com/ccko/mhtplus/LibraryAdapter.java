package com.ccko.mhtplus;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.*;
public class LibraryAdapter extends RecyclerView.Adapter<LibraryAdapter.ViewHolder> {
  private final List<LibraryItem> items = new ArrayList<>();
  private final Set<String> selectedIds = new HashSet<>();
  private boolean selectionMode = false;
  private final LibraryEventListener listener;
  public static final int VIEW_TYPE_LIST = 0;
  public static final int VIEW_TYPE_GRID = 1;
  private boolean isGridView = false;

  public void setGridView(boolean gridView) {
    this.isGridView = gridView;
    notifyDataSetChanged();
  }
  @Override
  public int getItemViewType(int position) {
    return isGridView ? VIEW_TYPE_GRID : VIEW_TYPE_LIST;
  }

  public interface LibraryEventListener {
    void onItemClick(LibraryItem item);

    void onSelectionChanged(int count);
  }

  public LibraryAdapter(LibraryEventListener listener) {
    this.listener = listener;
  }
  public void updateItems(List<LibraryItem> newItems) {
    this.items.clear();
    if (newItems != null) {
      this.items.addAll(newItems);
    }
    Set<String> validIds = new HashSet<>();
    for (LibraryItem item : this.items) {
      validIds.add(selectionKey(item));
    }
    int previousSelectionCount = selectedIds.size();
    selectedIds.retainAll(validIds);
    selectionMode = !selectedIds.isEmpty();
    notifyDataSetChanged();
    if (listener != null && previousSelectionCount != selectedIds.size()) {
      listener.onSelectionChanged(selectedIds.size());
    }
  }
  private String selectionKey(LibraryItem item) {
    return item.dir.getAbsolutePath();
  }
  private void toggleSelection(LibraryItem item, int position) {
    String key = selectionKey(item);
    if (selectedIds.contains(key)) {
      selectedIds.remove(key);
    } else {
      selectedIds.add(key);
    }
    selectionMode = !selectedIds.isEmpty();
    if (position >= 0 && position < items.size()) {
      notifyItemChanged(position);
    }
    if (listener != null) {
      listener.onSelectionChanged(selectedIds.size());
    }
  }
  public void exitSelectionMode() {
    selectionMode = false;
    selectedIds.clear();
    notifyDataSetChanged();
    if (listener != null)
      listener.onSelectionChanged(0);
  }
  public Set<File> getSelectedDirectories() {
    Set<File> dirs = new HashSet<>();
    for (LibraryItem item : items) {
      if (selectedIds.contains(selectionKey(item))) {
        dirs.add(item.dir);
      }
    }
    return dirs;
  }
  @NonNull
  @Override
  public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
    int layoutId = (viewType == VIEW_TYPE_GRID) ? R.layout.item_library_grid
      : R.layout.item_library_row;
    View view = LayoutInflater.from(parent.getContext()).inflate(layoutId, parent, false);
    return new ViewHolder(view);
  }
  @Override
  public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
    LibraryItem item = items.get(position);
    // Title logic
    String displayTitle = (item.title == null || item.title.isEmpty()) ? item.folderName
      : item.title;
    holder.title.setText(displayTitle);
    // Date Formatting - only set if subtitle exists (it might be hidden in grid)
    if (holder.subtitle != null) {
      SimpleDateFormat sdf = new SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault());
      holder.subtitle.setText(sdf.format(new Date(item.timestamp)));
    }
    // Icon Logic - iconItem exists in both, so no null check needed
    holder.iconItem.setImageResource(item.isPage ? R.drawable.ic_file : R.drawable.ic_folder);
    // FIX: Null check for views that only exist in the List layout
    if (holder.iconFolderArrow != null) {
      holder.iconFolderArrow.setVisibility(item.isPage ? View.GONE : View.VISIBLE);
    }
    // Selection UI logic
    boolean isSelected = selectedIds.contains(item.folderName);
    if (holder.checkbox != null) {
      holder.checkbox.setVisibility(selectionMode ? View.VISIBLE : View.GONE);
      holder.checkbox.setChecked(isSelected);
    }
    holder.itemView.setActivated(isSelected);
    // Click Logic
    holder.itemView.setOnClickListener(v -> {
      int currentPosition = holder.getBindingAdapterPosition();
      if (currentPosition == RecyclerView.NO_POSITION) {
        return;
      }
      LibraryItem currentItem = items.get(currentPosition);
      if (selectionMode) {
        toggleSelection(currentItem, currentPosition);
      } else if (listener != null) {
        listener.onItemClick(currentItem);
      }
    });
    holder.itemView.setOnLongClickListener(v -> {
      int currentPosition = holder.getBindingAdapterPosition();
      if (currentPosition == RecyclerView.NO_POSITION) {
        return false;
      }
      if (!selectionMode) {
        toggleSelection(items.get(currentPosition), currentPosition);
        return true;
      }
      return false;
    });
    if (holder.checkbox != null) {
      holder.checkbox.setOnClickListener(v -> {
        int currentPosition = holder.getBindingAdapterPosition();
        if (currentPosition != RecyclerView.NO_POSITION && selectionMode) {
          toggleSelection(items.get(currentPosition), currentPosition);
        }
      });
    }
  }
  @Override
  public int getItemCount() {
    return items.size();
  }

  static class ViewHolder extends RecyclerView.ViewHolder {
    TextView title, subtitle;
    ImageView iconItem, iconFolderArrow;
    CheckBox checkbox;

    ViewHolder(View v) {
      super(v);
      title = v.findViewById(R.id.title);
      subtitle = v.findViewById(R.id.subtitle);
      iconItem = v.findViewById(R.id.icon_item);
      iconFolderArrow = v.findViewById(R.id.icon_folder_arrow);
      checkbox = v.findViewById(R.id.checkbox_select);
    }
  }
}
