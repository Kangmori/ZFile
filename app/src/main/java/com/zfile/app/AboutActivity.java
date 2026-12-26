package com.zfile.app;

import android.content.pm.PackageInfo;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.zfile.app.archive.Native7z;
import com.zfile.app.ui.UiStyle;

public class AboutActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_about);

        App.applySystemBarAppearance(this);

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());

        View heroCard = findViewById(R.id.heroCard);
        heroCard.setBackground(UiStyle.roundRect(
                UiStyle.primaryContainer(this), UiStyle.dp(this, 28)));
        View ossCard = findViewById(R.id.ossCard);
        ossCard.setBackground(UiStyle.roundRect(
                UiStyle.surfaceContainerLow(this), UiStyle.dp(this, 22)));
        TextView versionView = findViewById(R.id.version);
        versionView.setBackground(UiStyle.roundRect(
                UiStyle.secondaryContainer(this), UiStyle.dp(this, 14)));

        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets b = insets.getInsets(WindowInsetsCompat.Type.systemBars()
                    | WindowInsetsCompat.Type.displayCutout());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsetsCompat.CONSUMED;
        });

        String version = "?";
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            version = pi.versionName + " (" + pi.getLongVersionCode() + ")";
        } catch (Throwable ignored) {
        }

        versionView.setText(getString(R.string.about_version, version));
        ((TextView) findViewById(R.id.intro)).setText(R.string.about_intro);
        ((TextView) findViewById(R.id.oss)).setText(R.string.about_oss_body);

        String engine = Native7z.version();
        if (!engine.isEmpty()) {
            ((TextView) findViewById(R.id.intro)).append("\n\n" + engine);
        }
    }
}
