package com.offsec.nethunter.test;

import android.os.Bundle;
import android.view.View;
import android.widget.FrameLayout;

import androidx.appcompat.app.AppCompatActivity;

import com.offsec.nethunter.R;

/**
 * Minimal stand-in for AppNavHomeActivity when hosting one fragment for a
 * lifecycle or screenshot test. AppCompatActivity because the fragments cast
 * requireActivity() to a MenuHost and register menu providers; the window's
 * own action bar is kept (the phone path — the real activity only wires a
 * Toolbar on watch, where the theme drops the window bar).
 */
public class HostActivity extends AppCompatActivity {

    /** Container the fragment under test is attached to. */
    public static final int CONTAINER_ID;

    static {
        CONTAINER_ID = View.generateViewId();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(R.style.Theme_Nethunter);
        super.onCreate(savedInstanceState);
        FrameLayout container = new FrameLayout(this);
        container.setId(CONTAINER_ID);
        setContentView(container);
    }
}
