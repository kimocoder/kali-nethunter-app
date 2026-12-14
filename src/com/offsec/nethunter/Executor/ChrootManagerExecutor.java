package com.offsec.nethunter.Executor;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.offsec.nethunter.ChrootManagerFragment;
import com.offsec.nethunter.command.CommandConsoleBuffer;
import com.offsec.nethunter.utils.NhPaths;
import com.offsec.nethunter.utils.ShellExecuter;

import java.io.BufferedReader;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.MalformedURLException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ChrootManagerExecutor {
    private static final String TAG = "ChrootMgrExec";
    /** The operation in flight, so a recreated view can re-attach its listener. */
    private static volatile ChrootManagerExecutor activeInstance;
    private final ExecutorService executorService = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private ChrootManagerExecutorListener listener;
    private final ShellExecuter exe = new ShellExecuter();
    private final int ACTIONCODE;
    private int resultCode;
    private final ArrayList<String> resultString = new ArrayList<>();
    public static final int CHECK_CHROOT = 0;
    public static final int MOUNT_CHROOT = 1;
    public static final int UNMOUNT_CHROOT = 2;
    public static final int INSTALL_CHROOT = 3;
    public static final int BACKUP_CHROOT = 4;
    public static final int REMOVE_CHROOT = 5;
    public static final int DOWNLOAD_CHROOT = 6;
    public static final int FIND_CHROOT = 7;
    public static final int ISSUE_BANNER = 8;
    public ChrootManagerExecutor(Integer ACTIONCODE){
        this.ACTIONCODE = ACTIONCODE;
    }

    /** The running operation, if any — null once everything finished. */
    public static ChrootManagerExecutor getActiveInstance() {
        return activeInstance;
    }

    /**
     * Runs the action on the executor thread. The console buffer receives the
     * command output live (it is thread-safe); the fragment's TechConsoleView
     * mirrors it.
     */
    public void execute(CommandConsoleBuffer console, Object... objects) {
        mainHandler.post(this::onPreExecute);
        executorService.submit(() -> {
            try {
                doInBackground(console, objects);
            } finally {
                mainHandler.post(this::onPostExecute);
            }
        });
    }

    private void onPreExecute() {
        ChrootManagerFragment.isExecutorRunning = true;
        activeInstance = this;
        if (listener != null) {
            listener.onExecutorPrepare();
        }
    }

    protected void doInBackground(CommandConsoleBuffer console, Object... objects) {
        switch (ACTIONCODE) {
            case ISSUE_BANNER:
                // static informational banner (about text), line-split for the console
                for (String line : objects[0].toString().split("\n")) {
                    console.append(line);
                }
                resultCode = 0;
                break;
            case CHECK_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"status\" -p " + objects[0], console);
                break;
            case MOUNT_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/bootkali_init", console);
                runRoot("sleep 1 && " + NhPaths.CHROOT_INITD_SCRIPT_PATH, console);

                if (resultCode == 0) {
                    String symlinkCheckCmd =
                            "ARCH=\"" + NhPaths.ARCH_FOLDER + "\"; " +
                                    "BASE=\"/data/local/nhsystem\"; " +
                                    "TARGET=\"$BASE/$ARCH\"; " +
                                    "LINK=\"$BASE/kalifs\"; " +
                                    "if [ ! -d \"$TARGET\" ]; then " +
                                    "  echo \"[-] Chroot directory missing: $TARGET\"; " +
                                    "elif [ ! -L \"$LINK\" ] || [ \"$(readlink -f \"$LINK\")\" != \"$(readlink -f \"$TARGET\")\" ]; then " +
                                    "  echo \"[i] Fixing kalifs symlink -> $TARGET\"; " +
                                    "  rm -f \"$LINK\" && ln -s \"$TARGET\" \"$LINK\" && " +
                                    "    echo \"[+] kalifs symlink fixed.\" || echo \"[-] Failed to create kalifs symlink.\"; " +
                                    "else " +
                                    "  echo \"[i] kalifs symlink OK -> $(readlink -f \"$LINK\")\"; " +
                                    "fi";
                    runRoot(symlinkCheckCmd, console);
                }
                break;
            case UNMOUNT_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/killkali", console);
                break;
            case INSTALL_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"restore " + objects[0] + " " + objects[1] + "\"", console);
                break;
            case REMOVE_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"remove " + NhPaths.CHROOT_PATH() + "\"", console);
                break;
            case BACKUP_CHROOT:
                resultCode = runRoot(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"backup " + objects[0].toString() + " " + objects[1].toString() + "\"", console);
                break;
            case FIND_CHROOT:
                resultString.addAll(Arrays.asList(new ShellExecuter().RunAsRootOutput(NhPaths.APP_SCRIPTS_PATH + "/chrootmgr -c \"findchroot\"").split("\\n")));
                break;
            case DOWNLOAD_CHROOT:
                try {
                    console.append("[!] The download has been started. Please wait.");
                    int count;
                    String[] servers = {ChrootManagerFragment.PRIMARY_IMAGE_SERVER, ChrootManagerFragment.SECONDARY_IMAGE_SERVER};
                    boolean success = false;
                    Exception lastException = null;

                    for (String server : servers) {
                        console.append("[!] Trying to download from: " + server);
                        console.append("[!] Download started.");
                        BufferedInputStream reader = null;
                        BufferedOutputStream writer = null;

                        try {
                            String imagePath = objects[1].toString();
                            if (imagePath.contains("minimal") && imagePath.contains("arm64")) {
                                imagePath = "/nethunter-images/current/rootfs/kali-nethunter-rootfs-minimal-arm64.tar.xz";
                            }
                            URL url = new URL("https://" + server + imagePath);
                            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
                            int lengthOfFile = connection.getContentLength();

                            InputStream input = connection.getInputStream();
                            reader = new BufferedInputStream(input);
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                writer = new BufferedOutputStream(Files.newOutputStream(Paths.get(objects[2].toString())));
                            } else {
                                writer = new BufferedOutputStream(new FileOutputStream(objects[2].toString()));
                            }

                            byte[] data = new byte[1024];
                            long bytes = 0;

                            while ((count = reader.read(data)) != -1) {
                                bytes += count;
                                if (lengthOfFile > 0) {
                                    int progress = (int) ((bytes / (float) lengthOfFile) * 100);
                                    publishProgress(progress);
                                }
                                if (writer != null) {
                                    writer.write(data, 0, count);
                                }
                            }

                            console.append("[+] Download completed. It's time to install from storage.");
                            resultCode = 0;
                            success = true;
                            break;

                        } catch (MalformedURLException e) {
                            console.append("[-] Invalid URL: " + e.getMessage());
                            lastException = e;
                        } catch (IOException e) {
                            console.append("[-] I/O error: " + e.getMessage());
                            lastException = e;
                        } catch (SecurityException e) {
                            console.append("[-] Security error: " + e.getMessage());
                            lastException = e;
                        } finally {
                            try {
                                if (reader != null) reader.close();
                                if (writer != null) writer.close();
                            } catch (IOException e) {
                                console.append("[-] Error closing streams: " + e.getMessage());
                            }
                        }
                    }

                    if (!success) {
                        console.append("[-] Download failed: " + (lastException != null ? lastException.getMessage() : "unknown error"));
                        resultCode = 1;
                    }
                } catch (Exception e) {
                    console.append("[-] Unexpected error: " + e.getMessage());
                    resultCode = 1;
                }
                break;
        }
    }

    /**
     * One root command under su, stdout + stderr streamed line by line into the
     * console buffer (merged, like the old TextView logger but view-free and
     * thread-safe). Long operations run to completion on purpose — a chroot
     * restore can outlive any sane deadline.
     */
    private int runRoot(String command, CommandConsoleBuffer console) {
        int code = -1;
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-mm")
                    .redirectErrorStream(true)
                    .start();
            java.io.OutputStream stdin = process.getOutputStream();
            stdin.write((command + '\n').getBytes());
            stdin.write("exit\n".getBytes());
            stdin.flush();
            stdin.close();
            BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
            String line;
            while ((line = reader.readLine()) != null) {
                console.append(line);
            }
            reader.close();
            process.waitFor();
            process.destroy();
            code = process.exitValue();
        } catch (IOException e) {
            Log.e(TAG, "IOException while executing: " + command, e);
            console.append("[-] Failed to run: " + command);
        } catch (InterruptedException e) {
            Log.e(TAG, "Interrupted while executing: " + command, e);
            Thread.currentThread().interrupt();
        } finally {
            // chroot restores run for many minutes; never leave their su alive
            if (process != null) process.destroy();
        }
        return code;
    }

    private void publishProgress(int progress) {
        mainHandler.post(() -> {
            if (listener != null) {
                listener.onExecutorProgressUpdate(progress);
            }
        });
    }

    private void onPostExecute() {
        // clear the in-flight markers first so a listener re-attached by a
        // recreated view sees a finished world, not a running one
        if (activeInstance == this) activeInstance = null;
        ChrootManagerFragment.isExecutorRunning = false;
        if (listener != null) {
            listener.onExecutorFinished(resultCode, resultString);
        }
    }

    public void setListener(ChrootManagerExecutorListener listener) {
        this.listener = listener;
    }

    public interface ChrootManagerExecutorListener {
        void onExecutorPrepare();
        void onExecutorProgressUpdate(int progress);
        void onExecutorFinished(int resultCode, ArrayList<String> resultString);
    }
}
