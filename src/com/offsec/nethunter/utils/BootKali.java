package com.offsec.nethunter.utils;

import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;

/**
 * Created by jmingov on 11/15/15.
 * <p>
 * BootKali
 * *********
 * <p>
 * This class has 2 main functions:

 * <p>
 * 1.- Send commands to kali:
 * <p>
 *
 *    - new BootKali(CMD).run() and new BootKali(CMD).run_bg()
 * EX:
 * String response = new BootKali("ls -l;uname -a;id;whoami").run()
 *        // Response is a string. :p
 * EX:
 * new BootKali("ls -l;uname -a;id;whoami").run_bg()
 *        // This has no output, is runned in the background
 * <p>
 **********
 * 2.- Generate commands to pass to the term apk as intent (only generate)
 * <p>
 *
 * EX:
 *  OPEN KALI TERMINAL :: GET_KALI_SHELL_CMD()
 * <p>
 *     String cmd = new BootKali("").GET_KALI_SHELL_CMD() // returns the cmd.
 *     // launck intent
 * <p>
 * EX:
 *  pass comands to fenerate the terminal equivalent :: GET_KALI_SHELL_CMD()
 * <p>
 *     String cmd = new BootKali("ls -l;uname -a;id;whoami").GET_TERM_CMD() // returns the cmd.
 *     // launck intent
 *
 *
 */
public class BootKali {
    private static final String TAG = "BootKali";
    public final String TERM_CMD;
    private final String KALI_ENV;
    private final String KALI_COMMAND;
    public final String FULL_CMD;
    private final String SPACE = " ";
    private final String SINGLEQ = "'";
    private final String BOOTKALI;

    public BootKali(String cmd) {
        this.KALI_ENV = GET_KALI_ENV();
        this.KALI_COMMAND = GEN__KALI_CMD(cmd);
        this.BOOTKALI = GEN_BOOTKALI();
        this.TERM_CMD = this.BOOTKALI + GEN__KALI_TERM_CMD(cmd);
        this.FULL_CMD = this.BOOTKALI + KALI_COMMAND;
        // Log all cmd if needed
        //Log.d("BOOTKALI", this.BOOTKALI);
        //Log.d("COMMAND", this.KALI_COMMAND);
    }

    private String GET_KALI_ENV() {
        // add strings here, they will be in the kali env
        String[] ENV = {
                "USER=root",
                "SHELL=/bin/bash",
                "MAIL=/var/mail/root",
                "PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
                "TERM=linux",
                "HOME=/root",
                "LOGNAME=root",
                "SHLVL=1",
                "TMPDIR=/tmp",
                "YOU_KNOW_WHAT=THIS_IS_KALI_LINUX_NETHUNTER_FROM_JAVA_BINKY"
        };
        StringBuilder ENV_OUT = new StringBuilder();
        for (String aENV : ENV) {
            ENV_OUT.append("export ").append(aENV).append(" && ");
        }
        return ENV_OUT.toString();
    }

    private String GEN_BOOTKALI() {
        return "chroot" + SPACE + NhPaths.CHROOT_PATH() + SPACE;
    }

    private String GEN__KALI_CMD(String cmd) {
        // return "/bin/bash -c" + SPACE + SINGLEQ + KALI_ENV + CLEAR_TERM + cmd + SINGLEQ;
        return "/bin/bash -c" + SPACE + SINGLEQ + KALI_ENV + cmd + SINGLEQ;
    }

    private String GEN__KALI_TERM_CMD(String cmd) {
        // return "/bin/bash -c" + SPACE + SINGLEQ + KALI_ENV + CLEAR_TERM + cmd + SINGLEQ;
        String CLEAR_TERM = "clear && ";
        return "/bin/bash -c" + SPACE + SINGLEQ + KALI_ENV + CLEAR_TERM + cmd + SINGLEQ;
    }

    /*
    * PUBLIC METHODS
     */

    // blocking with output
    // sends a command to kali
    public String run() {
        StringBuilder output = new StringBuilder();
        String line;
        Process process = null;
        try {
            process = Runtime.getRuntime().exec("su");
            OutputStream stdin = process.getOutputStream();
            InputStream stderr = process.getErrorStream();
            InputStream stdout = process.getInputStream();
            stdin.write((BOOTKALI + KALI_COMMAND).getBytes());
            stdin.flush();
            stdin.close();
            BufferedReader br = new BufferedReader(new InputStreamReader(stdout));
            while ((line = br.readLine()) != null) {
                output.append(line).append("\n");
            }
            br.close();
            br = new BufferedReader(new InputStreamReader(stderr));
            while ((line = br.readLine()) != null) {
                Log.e(TAG, "Shell out: " + output);
                Log.e(TAG, "Shell Error: " + line);
            }
            br.close();
            process.waitFor();
            process.destroy();

        } catch (IOException | InterruptedException e) {
            Log.e(TAG, "Error while executing Kali command.", e);
        } finally {
            if (process != null) process.destroy();
        }
        return output.toString();
    }

    // sends a command to kali
    // no blocking but atm no output
    public void run_bg() {
        new Thread(() -> {
            String output = "";
            String line;
            Process process = null;
            try {
                process = Runtime.getRuntime().exec("su");
                OutputStream stdin = process.getOutputStream();
                InputStream stderr = process.getErrorStream();
                //InputStream stdout = process.getInputStream();
                stdin.write((BOOTKALI + KALI_COMMAND).getBytes());
                stdin.flush();
                stdin.close();
                BufferedReader br = new BufferedReader(new InputStreamReader(stderr));
                while ((line = br.readLine()) != null) {
                    Log.e(TAG, "Shell out: " + output);
                    Log.e(TAG, "Shell Error: " + line);
                }
                br.close();
                process.waitFor();
                process.destroy();
            } catch (IOException | InterruptedException e) {
                Log.e(TAG, "Error while executing Kali command in run_bg().", e);
            } finally {
                if (process != null) process.destroy();
            }
        }).start();
    }
}