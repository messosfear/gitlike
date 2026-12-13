package com.gitlike.app;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import com.gitlike.app.data.GitHubClient;
import com.gitlike.app.util.Async;
import com.gitlike.app.util.Prefs;

/** Lets the user store and verify a GitHub personal access token. */
public class SettingsActivity extends Activity {

    private EditText tokenInput;
    private TextView accountStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        tokenInput = findViewById(R.id.token_input);
        accountStatus = findViewById(R.id.account_status);
        CheckBox showToken = findViewById(R.id.show_token);
        Button save = findViewById(R.id.btn_save_token);
        Button test = findViewById(R.id.btn_test);

        tokenInput.setText(Prefs.token(this));

        showToken.setOnCheckedChangeListener((buttonView, isChecked) -> {
            int selection = tokenInput.getSelectionEnd();
            if (isChecked) {
                tokenInput.setInputType(InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
            } else {
                tokenInput.setInputType(InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            }
            if (selection >= 0) {
                tokenInput.setSelection(Math.min(selection, tokenInput.getText().length()));
            }
        });

        save.setOnClickListener(v -> verify(tokenInput.getText().toString().trim(), true));
        test.setOnClickListener(v -> verify(tokenInput.getText().toString().trim(), false));

        updateStatus();
    }

    private void updateStatus() {
        String login = Prefs.login(this);
        accountStatus.setText(login.isEmpty()
                ? "Not verified. Add a token and tap Test connection."
                : "Signed in as " + login);
    }

    private void verify(final String token, final boolean save) {
        if (token.isEmpty()) {
            if (save) {
                Prefs.setToken(this, "");
                Prefs.setLogin(this, "");
                updateStatus();
                toast("Token cleared");
            } else {
                toast("Enter a token first");
            }
            return;
        }
        if (save) {
            Prefs.setToken(this, token);
        }
        accountStatus.setText("Checking…");
        Async.run(this, () -> new GitHubClient(token).getLogin(), new Async.Callback<String>() {
            @Override
            public void onSuccess(String login) {
                if (save) {
                    Prefs.setLogin(SettingsActivity.this, login);
                }
                accountStatus.setText("Signed in as " + login);
                toast("Connection OK");
            }

            @Override
            public void onError(Exception error) {
                accountStatus.setText("Not verified: " + Async.message(error));
                toast("Could not verify token");
            }
        });
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
