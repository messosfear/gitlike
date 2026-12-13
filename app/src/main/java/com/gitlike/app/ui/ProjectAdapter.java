package com.gitlike.app.ui;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.TextView;

import com.gitlike.app.R;
import com.gitlike.app.data.ProjectMeta;
import com.gitlike.app.data.RepoManager;

import java.util.ArrayList;
import java.util.List;

/** Adapter for the list of local projects shown on the main screen. */
public class ProjectAdapter extends BaseAdapter {

    private final LayoutInflater inflater;
    private final List<ProjectMeta> items = new ArrayList<>();

    public ProjectAdapter(Context context) {
        this.inflater = LayoutInflater.from(context);
    }

    public void setItems(List<ProjectMeta> projects) {
        items.clear();
        items.addAll(projects);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public ProjectMeta getItem(int position) {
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
            view = inflater.inflate(R.layout.item_project, parent, false);
        }
        ProjectMeta meta = getItem(position);
        TextView name = view.findViewById(R.id.project_name);
        TextView detail = view.findViewById(R.id.project_detail);

        name.setText(meta.fullName());

        String sync;
        if (meta.hasPendingCommit()) {
            sync = "unpushed commit " + RepoManager.shortSha(meta.pendingCommit);
        } else if (meta.headCommit != null && !meta.headCommit.isEmpty()) {
            sync = RepoManager.shortSha(meta.headCommit);
        } else {
            sync = "not synced";
        }
        String privacy = meta.isPrivate ? "private" : "public";
        detail.setText(meta.branch + "  •  " + privacy + "  •  " + sync);
        return view;
    }
}
