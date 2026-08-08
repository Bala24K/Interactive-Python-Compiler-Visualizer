package com.compiler;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/**
 * ProgramRunner — the final stage of the pipeline: takes the generated
 * x86-64 assembly (which already targets the SysV ABI, defines a plain
 * "main" label, and calls libc's printf — see CodeGenerator) and actually
 * assembles, links, and executes it, capturing real program output.
 *
 * Assembly
 * ↓
 * gcc (assembler + linker against libc)
 * ↓
 * Executable
 * ↓
 * Execution (time-boxed)
 * ↓
 * Program Output
 *
 * This is a genuine build-and-run step, not a simulation — it shells out
 * to the system's gcc toolchain. Both the compile and the run phases are
 * time-boxed so a buggy/infinite-looping generated program can't hang the
 * server, and everything happens in a throwaway temp directory that is
 * always cleaned up.
 */
public class ProgramRunner {

    private static final long COMPILE_TIMEOUT_SECONDS = 10;
    private static final long RUN_TIMEOUT_SECONDS = 5;
    private static final long MAX_OUTPUT_CHARS = 20_000;

    public static class RunResult {
        public final boolean assembled; // did gcc succeed?
        public final boolean executed; // did the binary run to completion (or get timed out)?
        public final String stdout;
        public final String stderr;
        public final Integer exitCode; // null if it never ran / was killed
        public final String error; // top-level failure summary, or null
        public final long tookMillis;
        public final String command; // the exact assemble/link command that was run, for diagnostics

        RunResult(boolean assembled, boolean executed, String stdout, String stderr,
                Integer exitCode, String error, long tookMillis, String command) {
            this.assembled = assembled;
            this.executed = executed;
            this.stdout = stdout;
            this.stderr = stderr;
            this.exitCode = exitCode;
            this.error = error;
            this.tookMillis = tookMillis;
            this.command = command;
        }
    }

    public static RunResult run(List<String> assemblyLines) {
        return new ProgramRunner().execute(assemblyLines);
    }

    private RunResult execute(List<String> lines) {
        Path dir = null;
        try {
            dir = Files.createTempDirectory("pvpc_");
            Path src = dir.resolve("prog.s");
            Files.writeString(src, String.join("\n", lines) + "\n");
            Path bin = dir.resolve("prog");

            // ── Assemble + link ──────────────────────────────────────────────
            // Use native gcc on non‑Windows or when WSL is unavailable.
            // On Windows with WSL, invoke gcc via the wsl.exe wrapper and translate
            // Windows paths (C:\\…) to WSL POSIX paths (/mnt/c/…).
            List<String> compileCmd;
            String cmdStr;
            if (isWindows() && wslAvailable()) {
                String wslSrc = toWslPath(src.toString());
                String wslBin = toWslPath(bin.toString());
                compileCmd = List.of("wsl", "gcc", "-o", wslBin, wslSrc);
                cmdStr = String.join(" ", compileCmd);
            } else {
                // When running on Windows without WSL, use Intel syntax flag for gcc
                compileCmd = List.of("gcc", "-masm=intel", "-o", bin.toString(), src.toString());
                cmdStr = String.join(" ", compileCmd);
            }
            ProcessBuilder compilePb = new ProcessBuilder(compileCmd);
            compilePb.directory(dir.toFile());
            Process cp;
            try {
                cp = compilePb.start();
            } catch (IOException e) {
                return new RunResult(false, false, "", "", null,
                        "Could not start gcc (" + e.getMessage()
                                + "). gcc must be installed and on PATH in whatever environment runs this server.",
                        0, cmdStr);
            }
            cp.getOutputStream().close();
            StreamGrabber compileOut = StreamGrabber.start(cp.getInputStream());
            StreamGrabber compileErr = StreamGrabber.start(cp.getErrorStream());
            boolean compileFinished = cp.waitFor(COMPILE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!compileFinished) {
                cp.destroyForcibly();
                return new RunResult(false, false, "", "", null,
                        "Assembler/linker timed out after " + COMPILE_TIMEOUT_SECONDS + "s.", 0, cmdStr);
            }
            String cErr = compileErr.get();
            if (cp.exitValue() != 0) {
                return new RunResult(false, false, "", truncate(cErr), cp.exitValue(),
                        "Assembly failed to build (gcc exited " + cp.exitValue() + ") — see stderr below.", 0,
                        cmdStr);
            }

            // ── Execute ────────────────────────────────────────────────────────
            long start = System.currentTimeMillis();
            List<String> runCmd;
            if (isWindows() && wslAvailable()) {
                String wslBin = toWslPath(bin.toString());
                runCmd = List.of("wsl", wslBin);
            } else {
                runCmd = List.of(bin.toString());
            }
            ProcessBuilder runPb = new ProcessBuilder(runCmd);
            runPb.directory(dir.toFile());
            Process rp = runPb.start();
            rp.getOutputStream().close();
            StreamGrabber out = StreamGrabber.start(rp.getInputStream());
            StreamGrabber err = StreamGrabber.start(rp.getErrorStream());

            boolean ranInTime = rp.waitFor(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            long took = System.currentTimeMillis() - start;
            if (!ranInTime) {
                rp.destroyForcibly();
                return new RunResult(true, false, truncate(out.get()), truncate(err.get()), null,
                        "Program timed out after " + RUN_TIMEOUT_SECONDS + "s (possible infinite loop).", took,
                        cmdStr);
            }

            int exit = rp.exitValue();
            return new RunResult(true, true, truncate(out.get()), truncate(err.get()), exit, null, took, cmdStr);

        } catch (Exception e) {
            return new RunResult(false, false, "", "", null, "Execution error: " + e.getMessage(), 0, null);
        } finally {
            if (dir != null)
                cleanup(dir);
        }
    }

    private static String truncate(String s) {
        if (s == null)
            return "";
        return s.length() > MAX_OUTPUT_CHARS ? s.substring(0, (int) MAX_OUTPUT_CHARS) + "\n… (truncated)" : s;
    }

    private static void cleanup(Path dir) {
        try (var stream = Files.walk(dir)) {
            stream.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    // ---------- Helper methods for WSL integration ----------
    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    private static boolean wslAvailable() {
        try {
            ProcessBuilder pb = new ProcessBuilder("wsl", "--list");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String toWslPath(String windowsPath) {
        // Convert C:\Path\File to /mnt/c/Path/File
        String path = windowsPath.replace('\\', '/');
        if (path.length() >= 2 && path.charAt(1) == ':') {
            char drive = Character.toLowerCase(path.charAt(0));
            path = "/mnt/" + drive + path.substring(2);
        }
        return path;
    }

    /** Reads an InputStream to completion on a background thread, non-blocking from the caller's side. */
    private static final class StreamGrabber {
        private final Future<String> future;

        private StreamGrabber(Future<String> future) {
            this.future = future;
        }

        static StreamGrabber start(InputStream is) {
            ExecutorService pool = Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "pvpc-stream-grabber");
                t.setDaemon(true);
                return t;
            });
            Future<String> f = pool.submit(() -> {
                try (BufferedReader r = new BufferedReader(new InputStreamReader(is))) {
                    StringBuilder sb = new StringBuilder();
                    int c;
                    while ((c = r.read()) != -1)
                        sb.append((char) c);
                    return sb.toString();
                }
            });
            pool.shutdown();
            return new StreamGrabber(f);
        }

        String get() {
            try {
                return future.get(RUN_TIMEOUT_SECONDS + COMPILE_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception e) {
                return "";
            }
        }
    }
}
