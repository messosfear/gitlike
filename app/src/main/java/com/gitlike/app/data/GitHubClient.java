package com.gitlike.app.data;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Minimal GitHub REST v3 client built only on {@link HttpURLConnection} and
 * {@link org.json}. No third-party HTTP or JSON libraries are used.
 *
 * <p>All methods are blocking and must be called from a background thread.
 */
public class GitHubClient {

    public static final String API_ROOT = "https://api.github.com";

    private final String token;
    private final String apiRoot;

    public GitHubClient(String token) {
        this(token, API_ROOT);
    }

    public GitHubClient(String token, String apiRoot) {
        this.token = token == null ? "" : token.trim();
        this.apiRoot = apiRoot == null || apiRoot.isEmpty() ? API_ROOT : apiRoot;
    }

    public boolean hasToken() {
        return !token.isEmpty();
    }

    // ---------------------------------------------------------------- account

    public JSONObject getUser() throws IOException, GitHubException, JSONException {
        return new JSONObject(get("/user"));
    }

    public String getLogin() throws IOException, GitHubException, JSONException {
        return getUser().optString("login");
    }

    public JSONArray listRepos() throws IOException, GitHubException, JSONException {
        return new JSONArray(get("/user/repos?per_page=100&sort=updated&affiliation=owner,collaborator"));
    }

    public JSONObject getRepo(String owner, String repo) throws IOException, GitHubException, JSONException {
        return new JSONObject(get("/repos/" + owner + "/" + repo));
    }

    public boolean repoExists(String owner, String repo) {
        try {
            getRepo(owner, repo);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public JSONObject createRepo(String name, String description, boolean isPrivate, boolean autoInit)
            throws IOException, GitHubException, JSONException {
        JSONObject body = new JSONObject();
        try {
            body.put("name", name);
            body.put("description", description == null ? "" : description);
            body.put("private", isPrivate);
            body.put("auto_init", autoInit);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        return new JSONObject(post("/user/repos", body));
    }

    // ---------------------------------------------------------------- refs / commits

    /** Returns the commit SHA a branch currently points at. */
    public String getBranchHead(String owner, String repo, String branch) throws IOException, GitHubException, JSONException {
        JSONObject ref = new JSONObject(get("/repos/" + owner + "/" + repo + "/git/ref/heads/" + branch));
        return ref.getJSONObject("object").getString("sha");
    }

    /** Returns the tree SHA for a commit. */
    public String getCommitTreeSha(String owner, String repo, String commitSha) throws IOException, GitHubException, JSONException {
        JSONObject commit = new JSONObject(get("/repos/" + owner + "/" + repo + "/git/commits/" + commitSha));
        return commit.getJSONObject("tree").getString("sha");
    }

    /** Returns the recursive tree (all blobs) for a tree SHA. */
    public JSONArray getTreeRecursive(String owner, String repo, String treeSha) throws IOException, GitHubException, JSONException {
        JSONObject tree = new JSONObject(get("/repos/" + owner + "/" + repo + "/git/trees/" + treeSha + "?recursive=1"));
        return tree.optJSONArray("tree");
    }

    public String getBlobBase64(String owner, String repo, String blobSha) throws IOException, GitHubException, JSONException {
        JSONObject blob = new JSONObject(get("/repos/" + owner + "/" + repo + "/git/blobs/" + blobSha));
        return blob.optString("content");
    }

    public String createBlob(String owner, String repo, String base64Content) throws IOException, GitHubException, JSONException {
        JSONObject body = new JSONObject();
        try {
            body.put("content", base64Content);
            body.put("encoding", "base64");
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        JSONObject result = new JSONObject(post("/repos/" + owner + "/" + repo + "/git/blobs", body));
        return result.getString("sha");
    }

    public String createTree(String owner, String repo, String baseTreeSha, JSONArray entries)
            throws IOException, GitHubException, JSONException {
        JSONObject body = new JSONObject();
        try {
            body.put("base_tree", baseTreeSha);
            body.put("tree", entries);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        JSONObject result = new JSONObject(post("/repos/" + owner + "/" + repo + "/git/trees", body));
        return result.getString("sha");
    }

    public String createCommit(String owner, String repo, String message, String treeSha, String parentSha)
            throws IOException, GitHubException, JSONException {
        JSONObject body = new JSONObject();
        try {
            body.put("message", message);
            body.put("tree", treeSha);
            JSONArray parents = new JSONArray();
            if (parentSha != null && !parentSha.isEmpty()) {
                parents.put(parentSha);
            }
            body.put("parents", parents);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        JSONObject result = new JSONObject(post("/repos/" + owner + "/" + repo + "/git/commits", body));
        return result.getString("sha");
    }

    public void createRef(String owner, String repo, String branch, String commitSha)
            throws IOException, GitHubException {
        JSONObject body = new JSONObject();
        try {
            body.put("ref", "refs/heads/" + branch);
            body.put("sha", commitSha);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        post("/repos/" + owner + "/" + repo + "/git/refs", body);
    }

    public void updateBranch(String owner, String repo, String branch, String commitSha, boolean force)
            throws IOException, GitHubException {
        JSONObject body = new JSONObject();
        try {
            body.put("sha", commitSha);
            body.put("force", force);
        } catch (JSONException e) {
            throw new IOException(e.getMessage(), e);
        }
        patch("/repos/" + owner + "/" + repo + "/git/refs/heads/" + branch, body);
    }

    // ---------------------------------------------------------------- transport

    public String get(String path) throws IOException, GitHubException {
        return request("GET", path, null);
    }

    public String post(String path, JSONObject body) throws IOException, GitHubException {
        return request("POST", path, body);
    }

    public String patch(String path, JSONObject body) throws IOException, GitHubException {
        return request("PATCH", path, body);
    }

    private String request(String method, String path, JSONObject body)
            throws IOException, GitHubException {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(path.startsWith("http") ? path : apiRoot + path);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(45000);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            conn.setRequestProperty("User-Agent", "GitLike-Android");
            if (!token.isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + token);
            }

            if (body != null) {
                byte[] payload = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(payload.length);
                OutputStream os = conn.getOutputStream();
                try {
                    os.write(payload);
                } finally {
                    os.close();
                }
            }

            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String response = readFully(stream);

            if (code < 200 || code >= 300) {
                throw new GitHubException(code, extractError(code, response));
            }
            return response;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static String readFully(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int read;
        try {
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        } finally {
            in.close();
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String extractError(int code, String response) {
        String message = null;
        try {
            JSONObject json = new JSONObject(response);
            message = json.optString("message", null);
            if (message == null || message.isEmpty()) {
                message = json.optString("error", null);
            }
        } catch (Exception ignored) {
            // Response was not JSON; fall through to a generic message.
        }
        if (message == null || message.isEmpty()) {
            message = response == null || response.isEmpty() ? "HTTP " + code : response;
        }
        if (code == 401) {
            message = "Authentication failed. Check your GitHub token in Settings. (" + message + ")";
        } else if (code == 403 || code == 429) {
            message = "Request refused or rate limited by GitHub: " + message;
        } else if (code == 404) {
            message = "Not found: " + message;
        }
        return message;
    }
}
