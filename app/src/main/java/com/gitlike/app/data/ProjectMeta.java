package com.gitlike.app.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Metadata for one local project. Persisted as {@code .gitlike/meta.json} inside
 * the project directory. It records the remote coordinates, the last synced
 * commit, a pending (committed but not pushed) commit and the staging area.
 */
public class ProjectMeta {

    public String slug = "";
    public String name = "";
    public String owner = "";
    public String repo = "";
    public String branch = "main";
    public String remoteUrl = "";
    public boolean isPrivate;

    /** Last commit known to be on the remote (the local HEAD). */
    public String headCommit = "";
    public String headTree = "";

    /** A commit object created on GitHub but not yet pointed at by the branch. */
    public String pendingCommit = "";
    public String pendingTree = "";
    public String pendingMessage = "";

    /** Tracked path -> blob sha at {@link #headCommit}. Used to diff during pull. */
    public final Map<String, String> blobs = new LinkedHashMap<>();

    /** Paths changed by the pending commit: value is blob sha, or null for deletion. */
    public final Map<String, String> pendingChanges = new LinkedHashMap<>();

    /** Relative paths staged for the next commit. */
    public final List<String> staged = new ArrayList<>();

    public String fullName() {
        return owner + "/" + repo;
    }

    public boolean hasPendingCommit() {
        return pendingCommit != null && !pendingCommit.isEmpty();
    }

    public boolean isStaged(String path) {
        return staged.contains(path);
    }

    public void stage(String path) {
        if (!staged.contains(path)) {
            staged.add(path);
        }
    }

    public void unstage(String path) {
        staged.remove(path);
    }

    // ---------------------------------------------------------------- json

    public JSONObject toJson() throws JSONException {
        JSONObject json = new JSONObject();
        json.put("slug", slug);
        json.put("name", name);
        json.put("owner", owner);
        json.put("repo", repo);
        json.put("branch", branch);
        json.put("remoteUrl", remoteUrl);
        json.put("private", isPrivate);
        json.put("headCommit", headCommit);
        json.put("headTree", headTree);
        json.put("pendingCommit", pendingCommit);
        json.put("pendingTree", pendingTree);
        json.put("pendingMessage", pendingMessage);

        JSONObject blobsJson = new JSONObject();
        for (Map.Entry<String, String> e : blobs.entrySet()) {
            blobsJson.put(e.getKey(), e.getValue());
        }
        json.put("blobs", blobsJson);

        JSONObject changesJson = new JSONObject();
        for (Map.Entry<String, String> e : pendingChanges.entrySet()) {
            changesJson.put(e.getKey(), e.getValue() == null ? JSONObject.NULL : e.getValue());
        }
        json.put("pendingChanges", changesJson);

        json.put("staged", new JSONArray(staged));
        return json;
    }

    public static ProjectMeta fromJson(JSONObject json) {
        ProjectMeta m = new ProjectMeta();
        m.slug = json.optString("slug");
        m.name = json.optString("name");
        m.owner = json.optString("owner");
        m.repo = json.optString("repo");
        m.branch = json.optString("branch", "main");
        m.remoteUrl = json.optString("remoteUrl");
        m.isPrivate = json.optBoolean("private", false);
        m.headCommit = json.optString("headCommit");
        m.headTree = json.optString("headTree");
        m.pendingCommit = json.optString("pendingCommit");
        m.pendingTree = json.optString("pendingTree");
        m.pendingMessage = json.optString("pendingMessage");

        JSONObject blobsJson = json.optJSONObject("blobs");
        if (blobsJson != null) {
            Iterator<String> keys = blobsJson.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                m.blobs.put(key, blobsJson.optString(key));
            }
        }

        JSONObject changesJson = json.optJSONObject("pendingChanges");
        if (changesJson != null) {
            Iterator<String> keys = changesJson.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object value = changesJson.opt(key);
                m.pendingChanges.put(key, value == JSONObject.NULL ? null : String.valueOf(value));
            }
        }

        JSONArray stagedJson = json.optJSONArray("staged");
        if (stagedJson != null) {
            for (int i = 0; i < stagedJson.length(); i++) {
                m.staged.add(stagedJson.optString(i));
            }
        }
        return m;
    }
}
