package com.gitlike.app.util;

import android.app.Activity;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs blocking work off the main thread and posts results back to the UI thread. */
public final class Async {

    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);

    public interface Job<T> {
        T run() throws Exception;
    }

    public interface Callback<T> {
        void onSuccess(T result);

        void onError(Exception error);
    }

    private Async() {
    }

    public static <T> void run(final Activity activity, final Job<T> job, final Callback<T> callback) {
        POOL.execute(() -> {
            try {
                final T result = job.run();
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        callback.onSuccess(result);
                    }
                });
            } catch (final Exception error) {
                activity.runOnUiThread(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        callback.onError(error);
                    }
                });
            }
        });
    }

    public static String message(Throwable error) {
        if (error == null) {
            return "Unknown error";
        }
        String message = error.getMessage();
        if (message == null || message.trim().isEmpty()) {
            message = error.getClass().getSimpleName();
        }
        return message;
    }
}
