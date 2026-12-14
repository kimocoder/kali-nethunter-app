package com.offsec.nethunter;

import android.app.Activity;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import com.offsec.nethunter.databinding.SourceBinding;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;
import com.offsec.nethunter.utils.TechSystemUi;

import java.util.Locale;

import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.NavUtils;

public class EditSourceActivity extends AppCompatActivity {
    private String configFilePath = "";
    private Activity activity;
    private SourceBinding binding;
    private final ShellExecuter exe = new ShellExecuter();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // watch: no rotation on tilt
        if (com.offsec.nethunter.utils.WatchUi.isWatch(this)) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_NOSENSOR);
        }
        super.onCreate(savedInstanceState);
        activity = this;
        Bundle b = getIntent().getExtras();
        assert b != null;
        configFilePath = b.getString("path");
        binding = SourceBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        // The old fixed darkTitle status bar is gone; the helper follows DayNight @color/system_bg.
        TechSystemUi.apply(this);

        binding.source.setText(String.format(Locale.getDefault(),getString(R.string.loading_file), configFilePath));
        exe.ReadFile_ASYNC(configFilePath, binding.source);

        binding.update.setOnClickListener(this::updateSource);

        ActionBar ab = getSupportActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }
        NhPaths.showMessage(activity, "File Loaded");
    }

    @Override
    protected void onDestroy() {
        binding = null;
        super.onDestroy();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            NavUtils.navigateUpFromSameTask(this);
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    public void updateSource(View view) {
        SourceBinding b = binding;
        if (b == null) return;
        String newSource = b.source.getText().toString();
        boolean isSaved = exe.SaveFileContents(newSource, configFilePath);
        if (isSaved) {
            NhPaths.showMessage(activity,"Source updated");
        } else {
            NhPaths.showMessage(activity,"Source not updated");
        }
    }
}