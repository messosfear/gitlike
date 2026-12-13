package com.gitlike.app.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.gitlike.app.R;
import com.gitlike.app.data.FileEntry;
import com.gitlike.app.data.ProjectMeta;

import java.util.ArrayList;
import java.util.List;

/** Adapter for entries inside a project folder. */
public class FileAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<FileEntry> items = new ArrayList<>();
    private ProjectMeta meta;

    public FileAdapter(Context context) {
        this.inflater = LayoutInflater.from(context);
    }

    public void setData(ProjectMeta meta, List<FileEntry> entries) {
        this.meta = meta;
        items.clear();
        items.addAll(entries);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public FileEntry getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        View view = convertView;
        if (view == null) {
            view = inflater.inflate(R.layout.item_file, parent, false);
        }
        FileEntry entry = getItem(position);
        TextView name = view.findViewById(R.id.file_name);
        TextView state = view.findViewById(R.id.file_state);

        if (entry.directory) {
            name.setText(entry.name + "/");
            state.setText("folder");
        } else {
            name.setText(entry.name);
            boolean staged = meta != null && meta.isStaged(entry.path);
            state.setText(staged ? "staged" : "");
        }
        return view;
    }
}
