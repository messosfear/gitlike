package com.gitlike.app.data;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Implements the git-like operations requested by the app on top of the GitHub
 * Git Data REST API:
 *
 * <ul>
 *   <li><b>clone</b> - downloads every blob of a branch's tree</li>
 *   <li><b>pull</b> - downloads blobs whose SHA changed and removes deleted files</li>
 *   <li><b>commit</b> - creates blob + tree + commit objects (does not move the branch)</li>
 *   <li><b>push</b> - fast-forwards the branch ref to the pending commit</li>
 * </ul>
 *
 * All methods are blocking; call them from a background thread.
 */
public class RepoManager {

    private final ProjectStore store;
    private final GitHubClient client;

    public RepoManager(ProjectStore store, GitHubClient client) {
        this.store = store;
        this.client = client;
    }

    // ---------------------------------------------------------------- clone

    public void cloneRepository(ProjectMeta meta) throws IOException, GitHubException, JSONException {
        if (meta.branch == null || meta.branch.isEmpty()) {
            meta.branch = client.getRepo(meta.owner, meta.repo).optString("default_branch", "main");
        }
        String commitSha = waitForBranch(meta);
        String treeSha = client.getCommitTreeSha(meta.owner, meta.repo, commitSha);
        JSONArray tree = client.getTreeRecursive(meta.owner, meta.repo, treeSha);

        store.ensureWorkingDir(meta);
        Map<String, String> newBlobs = new LinkedHashMap<>();
        if (tree != null) {
            for (int i = 0; i < tree.length(); i++) {
                JSONObject entry = tree.optJSONObject(i);
                if (entry == null || !"blob".equals(entry.optString("type"))) {
                    continue;
                }
                String path = entry.optString("path");
                String sha = entry.optString("sha");
                if (path.isEmpty() || sha.isEmpty() || isReserved(path)) {
                    continue;
                }
                byte[] data = downloadBlob(meta, sha);
                ProjectStore.writeBytes(store.resolve(meta, path), data);
                newBlobs.put(path, sha);
            }
        }

        meta.blobs.clear();
        meta.blobs.putAll(newBlobs);
        meta.headCommit = commitSha;
        meta.headTree = treeSha;
        meta.pendingCommit = "";
        meta.pendingTree = "";
        meta.pendingMessage = "";
        meta.pendingChanges.clear();
        meta.staged.clear();
        store.save(meta);
    }

    /** Creates a README and the first commit for a freshly created, empty repository. */
    public void initializeRepository(ProjectMeta meta) throws IOException, GitHubException, JSONException {
        if (meta.branch == null || meta.branch.isEmpty()) {
            meta.branch = client.getRepo(meta.owner, meta.repo).optString("default_branch", "main");
        }
        String readme = "# " + meta.name + "\n";
        String base64 = Base64.encodeToString(readme.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                Base64.NO_WRAP);
        String blobSha = client.createBlob(meta.owner, meta.repo, base64);

        JSONArray entries = new JSONArray();
        try {
            JSONObject entry = new JSONObject();
            entry.put("path", "README.md");
            entry.put("mode", "100644");
            entry.put("type", "blob");
            entry.put("sha", blobSha);
            entries.put(entry);
        } catch (JSONException e) {
            throw new IOException("Could not build initial tree", e);
        }

        String treeSha = client.createTree(meta.owner, meta.repo, null, entries);
        String commitSha = client.createCommit(meta.owner, meta.repo, "Initial commit", treeSha, null);
        client.createRef(meta.owner, meta.repo, meta.branch, commitSha);
    }

    private String waitForBranch(ProjectMeta meta) throws IOException, GitHubException, JSONException {
        GitHubException last = null;
        for (int attempt = 0; attempt < 12; attempt++) {
            try {
                return client.getBranchHead(meta.owner, meta.repo, meta.branch);
            } catch (GitHubException e) {
                if (!e.isNotFound()) {
                    throw e;
                }
                last = e;
                try {
                    Thread.sleep(700);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        if (last != null) {
            throw new GitHubException(last.getStatusCode(),
                    "Branch '" + meta.branch + "' was not found. If the repository is empty, add a first file on GitHub first.");
        }
        throw new IOException("Branch '" + meta.branch + "' was not found");
    }

    // ---------------------------------------------------------------- pull

    public String pull(ProjectMeta meta) throws IOException, GitHubException, JSONException {
        if (meta.hasPendingCommit()) {
            throw new IOException("You have a commit waiting to be pushed. Push it, or discard it from the menu, before pulling.");
        }
        if (!meta.staged.isEmpty()) {
            throw new IOException("You have staged changes. Commit or unstage them before pulling.");
        }
        String remoteCommit = client.getBranchHead(meta.owner, meta.repo, meta.branch);
        if (remoteCommit.equals(meta.headCommit)) {
            return "Already up to date at " + shortSha(remoteCommit);
        }

        String remoteTree = client.getCommitTreeSha(meta.owner, meta.repo, remoteCommit);
        JSONArray tree = client.getTreeRecursive(meta.owner, meta.repo, remoteTree);

        Map<String, String> newBlobs = new LinkedHashMap<>();
        Map<String, String> downloads = new LinkedHashMap<>();
        List<String> conflicts = new ArrayList<>();
        if (tree != null) {
            for (int i = 0; i < tree.length(); i++) {
                JSONObject entry = tree.optJSONObject(i);
                if (entry == null || !"blob".equals(entry.optString("type"))) {
                    continue;
                }
                String path = entry.optString("path");
                String sha = entry.optString("sha");
                if (path.isEmpty() || sha.isEmpty() || isReserved(path)) {
                    continue;
                }
                String known = meta.blobs.get(path);
                File target = store.resolve(meta, path);
                if (!sha.equals(known) || !target.exists()) {
                    if (target.exists() && known != null && !gitBlobSha(target).equals(known)) {
                        conflicts.add(path);
                    } else {
                        downloads.put(path, sha);
                    }
                }
                newBlobs.put(path, sha);
            }
        }

        List<String> deletions = new ArrayList<>();
        for (String path : new ArrayList<>(meta.blobs.keySet())) {
            if (!newBlobs.containsKey(path)) {
                File target = store.resolve(meta, path);
                if (target.exists()) {
                    if (!gitBlobSha(target).equals(meta.blobs.get(path))) {
                        conflicts.add(path);
                    } else {
                        deletions.add(path);
                    }
                }
            }
        }

        if (!conflicts.isEmpty()) {
            throw new IOException("Pull stopped. These files have local changes that would be overwritten: "
                    + join(conflicts) + ". Commit or revert them first.");
        }

        int updated = 0;
        for (Map.Entry<String, String> download : downloads.entrySet()) {
            ProjectStore.writeBytes(store.resolve(meta, download.getKey()), downloadBlob(meta, download.getValue()));
            updated++;
        }
        int removed = 0;
        for (String path : deletions) {
            File target = store.resolve(meta, path);
            if (target.delete()) {
                pruneEmptyParents(meta, target.getParentFile());
                removed++;
            }
        }

        meta.blobs.clear();
        meta.blobs.putAll(newBlobs);
        meta.headCommit = remoteCommit;
        meta.headTree = remoteTree;
        store.save(meta);
        return "Pulled " + updated + " changed, " + removed + " removed. Now at " + shortSha(remoteCommit);
    }

    /** Abandons a commit that could not be pushed. Local files are left untouched. */
    public void discardPending(ProjectMeta meta) throws IOException {
        meta.pendingCommit = "";
        meta.pendingTree = "";
        meta.pendingMessage = "";
        meta.pendingChanges.clear();
        store.save(meta);
    }

    // ---------------------------------------------------------------- commit

    public String commit(ProjectMeta meta, String message) throws IOException, GitHubException, JSONException {
        if (message == null || message.trim().isEmpty()) {
            throw new IOException("Commit message is required.");
        }
        if (meta.hasPendingCommit()) {
            throw new IOException("A commit is already waiting to be pushed. Push it first.");
        }
        if (meta.staged.isEmpty()) {
            throw new IOException("Nothing staged. Use Stage on files first.");
        }

        JSONArray entries = new JSONArray();
        Map<String, String> changes = new LinkedHashMap<>();
        for (String path : new ArrayList<>(meta.staged)) {
            if (isReserved(path)) {
                continue;
            }
            File file = store.resolve(meta, path);
            try {
                JSONObject entry = new JSONObject();
                entry.put("path", path);
                entry.put("mode", "100644");
                entry.put("type", "blob");
                if (file.exists() && file.isFile()) {
                    String base64 = Base64.encodeToString(ProjectStore.readBytes(file), Base64.NO_WRAP);
                    String sha = client.createBlob(meta.owner, meta.repo, base64);
                    entry.put("sha", sha);
                    changes.put(path, sha);
                } else {
                    // A staged path with no file means a deletion.
                    entry.put("sha", JSONObject.NULL);
                    changes.put(path, null);
                }
                entries.put(entry);
            } catch (JSONException e) {
                throw new IOException("Could not build tree entry for " + path, e);
            }
        }

        String newTree = client.createTree(meta.owner, meta.repo, meta.headTree, entries);
        String newCommit = client.createCommit(meta.owner, meta.repo, message.trim(), newTree, meta.headCommit);

        meta.pendingCommit = newCommit;
        meta.pendingTree = newTree;
        meta.pendingMessage = message.trim();
        meta.pendingChanges.clear();
        meta.pendingChanges.putAll(changes);
        meta.staged.clear();
        store.save(meta);
        return "Committed " + shortSha(newCommit) + " (" + changes.size() + " file(s)). Push to publish.";
    }

    // ---------------------------------------------------------------- push

    public String push(ProjectMeta meta) throws IOException, GitHubException {
        if (!meta.hasPendingCommit()) {
            throw new IOException("Nothing to push. Create a commit first.");
        }
        try {
            client.updateBranch(meta.owner, meta.repo, meta.branch, meta.pendingCommit, false);
        } catch (GitHubException e) {
            if (e.isConflict()) {
                throw new GitHubException(e.getStatusCode(),
                        "Push rejected: the remote has newer commits. Pull first, then commit and push again.");
            }
            throw e;
        }

        meta.headCommit = meta.pendingCommit;
        meta.headTree = meta.pendingTree;
        for (Map.Entry<String, String> change : meta.pendingChanges.entrySet()) {
            if (change.getValue() == null) {
                meta.blobs.remove(change.getKey());
            } else {
                meta.blobs.put(change.getKey(), change.getValue());
            }
        }
        meta.pendingCommit = "";
        meta.pendingTree = "";
        meta.pendingMessage = "";
        meta.pendingChanges.clear();
        store.save(meta);
        return "Pushed " + shortSha(meta.headCommit) + " to " + meta.branch;
    }

    // ---------------------------------------------------------------- staging

    /** Stages every working file plus any tracked file that was deleted. */
    public int stageAll(ProjectMeta meta) throws IOException {
        int added = 0;
        for (String path : store.listAllFiles(meta)) {
            if (!meta.isStaged(path)) {
                meta.stage(path);
                added++;
            }
        }
        for (String tracked : new ArrayList<>(meta.blobs.keySet())) {
            if (!store.resolve(meta, tracked).exists() && !meta.isStaged(tracked)) {
                meta.stage(tracked);
                added++;
            }
        }
        store.save(meta);
        return added;
    }

    public void stage(ProjectMeta meta, String path) throws IOException {
        meta.stage(path);
        store.save(meta);
    }

    public void unstage(ProjectMeta meta, String path) throws IOException {
        meta.unstage(path);
        store.save(meta);
    }

    /** Deletes a working file/dir and stages the deletion for tracked files. */
    public void deletePath(ProjectMeta meta, String path) throws IOException {
        File target = store.resolve(meta, path);
        if (!target.exists()) {
            return;
        }
        List<String> tracked = new ArrayList<>();
        if (target.isDirectory()) {
            String prefix = path.endsWith("/") ? path : path + "/";
            for (String p : meta.blobs.keySet()) {
                if (p.equals(path) || p.startsWith(prefix)) {
                    tracked.add(p);
                }
            }
        } else if (meta.blobs.containsKey(path)) {
            tracked.add(path);
        }
        ProjectStore.deleteRecursive(target);
        for (String p : tracked) {
            meta.stage(p);
        }
        store.save(meta);
    }

    // ---------------------------------------------------------------- helpers

    private byte[] downloadBlob(ProjectMeta meta, String sha) throws IOException, GitHubException, JSONException {
        String content = client.getBlobBase64(meta.owner, meta.repo, sha);
        String cleaned = content.replaceAll("\\s", "");
        try {
            return Base64.decode(cleaned, Base64.NO_WRAP);
        } catch (IllegalArgumentException e) {
            throw new IOException("Could not decode blob " + shortSha(sha), e);
        }
    }

    private void pruneEmptyParents(ProjectMeta meta, File dir) throws IOException {
        File root = store.workingDir(meta).getCanonicalFile();
        File current = dir;
        while (current != null && !current.getCanonicalFile().equals(root)) {
            String[] children = current.list();
            if (children == null || children.length > 0) {
                break;
            }
            File parent = current.getParentFile();
            //noinspection ResultOfMethodCallIgnored
            current.delete();
            current = parent;
        }
    }


    private static boolean isReserved(String path) {
        return path.equals(".gitlike") || path.startsWith(".gitlike/");
    }

    /** Computes the git blob SHA-1 for a file, used to detect local edits. */
    private static String gitBlobSha(File file) throws IOException {
        byte[] data = ProjectStore.readBytes(file);
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            digest.update(("blob " + data.length + "\u0000").getBytes(StandardCharsets.UTF_8));
            digest.update(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IOException("SHA-1 is not available", e);
        }
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(values.get(i));
        }
        return sb.toString();
    }

    public static String shortSha(String sha) {
        if (sha == null) {
            return "?";
        }
        return sha.length() > 7 ? sha.substring(0, 7) : sha;
    }
}
