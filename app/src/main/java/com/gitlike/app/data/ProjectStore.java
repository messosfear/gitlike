package com.gitlike.app.data;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Owns the on-disk layout of local projects. Each project lives in
 * {@code <files>/projects/<slug>/} with the working tree under {@code files/}
 * and metadata under {@code .gitlike/}.
 */
public class ProjectStore {

    private static final String META_DIR = ".gitlike";
    private static final String META_FILE = "meta.json";
    private static final String WORK_DIR = "files";

    private final File root;

    public ProjectStore(Context context) {
        this(new File(context.getApplicationContext().getFilesDir(), "projects"));
    }

    public ProjectStore(File projectsRoot) {
        this.root = projectsRoot;
    }

    public File projectsRoot() {
        if (!root.exists()) {
            //noinspection ResultOfMethodCallIgnored
            root.mkdirs();
        }
        return root;
    }

    public File projectDir(String slug) {
        return new File(projectsRoot(), slug);
    }

    public File workingDir(ProjectMeta meta) {
        return new File(projectDir(meta.slug), WORK_DIR);
    }

    private File metaFile(ProjectMeta meta) {
        return new File(new File(projectDir(meta.slug), META_DIR), META_FILE);
    }

    public String makeSlug(String owner, String repo) {
        String raw = (owner + "_" + repo).toLowerCase(Locale.US);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.') {
                sb.append(c);
            } else {
                sb.append('-');
            }
        }
        String slug = sb.toString();
        return slug.isEmpty() ? "project" : slug;
    }

    public boolean exists(String slug) {
        return new File(new File(projectDir(slug), META_DIR), META_FILE).exists();
    }

    public List<ProjectMeta> listProjects() {
        List<ProjectMeta> projects = new ArrayList<>();
        File[] dirs = projectsRoot().listFiles();
        if (dirs == null) {
            return projects;
        }
        for (File dir : dirs) {
            if (!dir.isDirectory()) {
                continue;
            }
            File meta = new File(new File(dir, META_DIR), META_FILE);
            if (!meta.exists()) {
                continue;
            }
            try {
                String text = readText(meta);
                projects.add(ProjectMeta.fromJson(new JSONObject(text)));
            } catch (Exception ignored) {
                // Skip unreadable metadata rather than crashing the list.
            }
        }
        Collections.sort(projects, (a, b) -> a.fullName().compareToIgnoreCase(b.fullName()));
        return projects;
    }

    public ProjectMeta load(String slug) throws IOException {
        File meta = new File(new File(projectDir(slug), META_DIR), META_FILE);
        if (!meta.exists()) {
            throw new IOException("Project not found: " + slug);
        }
        try {
            return ProjectMeta.fromJson(new JSONObject(readText(meta)));
        } catch (Exception e) {
            throw new IOException("Could not read project metadata", e);
        }
    }

    public void save(ProjectMeta meta) throws IOException {
        File metaFile = metaFile(meta);
        File parent = metaFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Could not create metadata directory");
        }
        try {
            writeText(metaFile, meta.toJson().toString(2));
        } catch (Exception e) {
            throw new IOException("Could not save project metadata", e);
        }
    }

    public void delete(ProjectMeta meta) {
        deleteRecursive(projectDir(meta.slug));
    }

    /** Creates the working directory if needed and returns it. */
    public File ensureWorkingDir(ProjectMeta meta) throws IOException {
        File dir = workingDir(meta);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not create project directory");
        }
        return dir;
    }

    /** Resolves a relative path safely, rejecting any attempt to escape the project. */
    public File resolve(ProjectMeta meta, String relativePath) throws IOException {
        File root = workingDir(meta);
        String cleaned = relativePath == null ? "" : relativePath.replace('\\', '/');
        while (cleaned.startsWith("/")) {
            cleaned = cleaned.substring(1);
        }
        File file = new File(root, cleaned);
        String rootPath = root.getCanonicalPath();
        String filePath = file.getCanonicalPath();
        if (!filePath.equals(rootPath) && !filePath.startsWith(rootPath + File.separator)) {
            throw new IOException("Invalid path: " + relativePath);
        }
        return file;
    }

    /** Lists entries directly inside {@code relativeDir}, hiding the metadata folder. */
    public List<FileEntry> listEntries(ProjectMeta meta, String relativeDir) throws IOException {
        File dir = resolve(meta, relativeDir);
        List<FileEntry> entries = new ArrayList<>();
        File[] children = dir.listFiles();
        if (children == null) {
            return entries;
        }
        String base = relativeDir == null ? "" : relativeDir;
        if (!base.isEmpty() && !base.endsWith("/")) {
            base = base + "/";
        }
        for (File child : children) {
            if (child.getName().equals(META_DIR)) {
                continue;
            }
            entries.add(new FileEntry(child.getName(), base + child.getName(), child.isDirectory()));
        }
        Collections.sort(entries);
        return entries;
    }

    /** Recursively collects every file path relative to the working tree. */
    public List<String> listAllFiles(ProjectMeta meta) throws IOException {
        List<String> result = new ArrayList<>();
        collectFiles(workingDir(meta), workingDir(meta), result);
        Collections.sort(result);
        return result;
    }

    private void collectFiles(File root, File dir, List<String> out) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.getName().equals(META_DIR)) {
                continue;
            }
            if (child.isDirectory()) {
                collectFiles(root, child, out);
            } else {
                String rootPath = root.getAbsolutePath();
                String path = child.getAbsolutePath();
                String rel = path.substring(rootPath.length());
                if (rel.startsWith(File.separator)) {
                    rel = rel.substring(1);
                }
                out.add(rel.replace(File.separatorChar, '/'));
            }
        }
    }

    // ---------------------------------------------------------------- io helpers

    public static String readText(File file) throws IOException {
        byte[] data = readBytes(file);
        return new String(data, StandardCharsets.UTF_8);
    }

    public static byte[] readBytes(File file) throws IOException {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }

    public static void writeText(File file, String text) throws IOException {
        writeBytes(file, text.getBytes(StandardCharsets.UTF_8));
    }

    public static void writeBytes(File file, byte[] data) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Could not create directory: " + parent);
        }
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(data);
        }
    }

    public static void deleteRecursive(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
