package com.gitlike.app.util;

import android.content.Context;
import android.content.SharedPreferences;

import com.gitlike.app.data.GitHubClient;

/** Thin wrapper around private SharedPreferences for authentication settings. */
public final class Prefs {

    private static final String FILE = "gitlike_prefs";
    private static final String KEY_TOKEN = "github_token";
    private static final String KEY_LOGIN = "github_login";

    private Prefs() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static String token(Context context) {
        return prefs(context).getString(KEY_TOKEN, "");
    }

    public static void setToken(Context context, String token) {
        prefs(context).edit().putString(KEY_TOKEN, token == null ? "" : token.trim()).apply();
    }

    public static String login(Context context) {
        return prefs(context).getString(KEY_LOGIN, "");
    }

    public static void setLogin(Context context, String login) {
        prefs(context).edit().putString(KEY_LOGIN, login == null ? "" : login).apply();
    }

    public static GitHubClient client(Context context) {
        return new GitHubClient(token(context));
    }
}
