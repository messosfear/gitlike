package com.gitlike.app.data;

/** One entry (file or directory) inside a project's working tree. */
public class FileEntry implements Comparable<FileEntry> {

    public final String name;
    public final String path;
    public final boolean directory;

    public FileEntry(String name, String path, boolean directory) {
        this.name = name;
        this.path = path;
        this.directory = directory;
    }

    @Override
    public int compareTo(FileEntry other) {
        if (directory != other.directory) {
            return directory ? -1 : 1;
        }
        return name.compareToIgnoreCase(other.name);
    }
}
