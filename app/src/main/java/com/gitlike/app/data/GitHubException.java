package com.gitlike.app.data;

/** Thrown for any non-2xx response from the GitHub API. */
public class GitHubException extends Exception {

    private final int statusCode;

    public GitHubException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public int getStatusCode() {
        return statusCode;
    }

    public boolean isUnauthorized() {
        return statusCode == 401;
    }

    public boolean isNotFound() {
        return statusCode == 404;
    }

    public boolean isConflict() {
        return statusCode == 409 || statusCode == 422;
    }

    public boolean isRateLimited() {
        return statusCode == 403 || statusCode == 429;
    }
}
