package com.foremen.service.gdriveimport.script;

import com.foremen.config.gdrive.GdriveImportProperties;
import com.foremen.service.gdriveimport.parse.ParseGroup;
import com.foremen.service.gdriveimport.parse.ParseResult;
import com.foremen.service.gdriveimport.parse.ParseResultReader;
import com.foremen.service.gdriveimport.script.ScriptRunException.Code;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * FOR-05-04b (design B1, D1) - runs one Python parser as a child process and reads its envelope.
 *
 * <ul>
 *   <li>the scripts are copied from the classpath ({@code scripts-dir}) into a private temp
 *       directory on first use (and at startup), never executed from inside a jar;</li>
 *   <li>each run gets its own empty working directory, deleted afterwards, and a minimal
 *       environment: no proxy variables, no inherited secrets, {@code TMPDIR} in the run
 *       directory; the script reads a local file and needs no network;</li>
 *   <li>the process is killed (with its descendants) at {@code script-timeout} or when stdout
 *       exceeds {@link #DEFAULT_MAX_STDOUT_BYTES}; stderr is captured up to 4 KiB for the error.</li>
 * </ul>
 */
@Slf4j
@Component
public class ScriptRunner {

    /** Cap of stdout of one run. Real envelopes are well under 5 MB. */
    public static final long DEFAULT_MAX_STDOUT_BYTES = 20L * 1024 * 1024;

    private static final int MAX_STDERR_BYTES = 4096;
    private static final String ENTRY_SCRIPT = "run.py";
    private static final String CHECK_SCRIPT = "check.py";

    private final GdriveImportProperties props;
    private final long maxStdoutBytes;
    /** Fixed scripts directory (tests, plain filesystem {@code scripts-dir}); null: extract from classpath. */
    private final Path fixedScriptsDir;

    private Path extractedDir;

    @Autowired
    public ScriptRunner(GdriveImportProperties props) {
        this(props, DEFAULT_MAX_STDOUT_BYTES, null);
    }

    /** Test seam: custom stdout cap and a scripts directory that is used as is. */
    public ScriptRunner(GdriveImportProperties props, long maxStdoutBytes, Path scriptsDir) {
        this.props = props;
        this.maxStdoutBytes = maxStdoutBytes;
        this.fixedScriptsDir = scriptsDir;
        if (scriptsDir == null) {
            try {
                scriptsDir();
            } catch (RuntimeException e) {
                log.warn("Gdrive import parser scripts were not extracted at startup, will retry on first use: {}",
                        e.getMessage());
            }
        }
    }

    /** Runs the parser of {@code group} on {@code workbook} and returns the validated envelope. */
    public ParseResult run(ParseGroup group, Path workbook) {
        String stdout = runRaw(group, workbook);
        return ParseResultReader.read(group, stdout);
    }

    /** Runs the parser and returns the complete stdout (exit 0 and within the cap). */
    public String runRaw(ParseGroup group, Path workbook) {
        return runRaw(group, workbook, null);
    }

    /**
     * FOR-05-04c (design A1/A2) - runs the parser of {@code group} with {@code moduleSource} as the
     * group's module: the shared scripts are copied into the run directory, the group's module file
     * ({@code <group>.py}) is overwritten with the source, and {@code run.py} is started from there.
     * A {@code null} source runs the shipped script unchanged.
     */
    public ParseResult run(ParseGroup group, Path workbook, String moduleSource) {
        return ParseResultReader.read(group, runRaw(group, workbook, moduleSource));
    }

    /** Raw stdout variant of {@link #run(ParseGroup, Path, String)}. */
    public String runRaw(ParseGroup group, Path workbook, String moduleSource) {
        Path scripts = scriptsDir();
        Path runDir;
        try {
            runDir = Files.createTempDirectory("gdrive-run-");
        } catch (IOException e) {
            throw new ScriptRunException(Code.START_FAILED, "Cannot create the run directory: " + e.getMessage(), e);
        }
        try {
            if (moduleSource != null) {
                scripts = overlayScripts(scripts, runDir, group, moduleSource);
            }
            return execute(group, workbook.toAbsolutePath(), scripts, runDir);
        } finally {
            deleteQuietly(runDir);
        }
    }

    /** Copies the shared scripts into {@code runDir/scripts} and writes the group's module over them. */
    private static Path overlayScripts(Path scripts, Path runDir, ParseGroup group, String moduleSource) {
        Path overlay = runDir.resolve("scripts");
        try {
            Files.createDirectory(overlay);
            try (Stream<Path> files = Files.list(scripts)) {
                for (Path file : (Iterable<Path>) files.filter(p -> p.getFileName().toString().endsWith(".py"))::iterator) {
                    Files.copy(file, overlay.resolve(file.getFileName().toString()));
                }
            }
            Files.writeString(overlay.resolve(group.code().toLowerCase(java.util.Locale.ROOT) + ".py"),
                    moduleSource, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new ScriptRunException(Code.START_FAILED,
                    "Cannot prepare the run directory: " + e.getMessage(), e);
        }
        return overlay;
    }

    /**
     * FOR-05-04c (design A6) - runs {@code check.py} on {@code source} in the same sandbox (own run
     * directory, minimal environment, {@code script-timeout}) and returns its complete stdout.
     */
    public String runCheckRaw(String source) {
        Path scripts = scriptsDir();
        Path runDir;
        try {
            runDir = Files.createTempDirectory("gdrive-check-");
        } catch (IOException e) {
            throw new ScriptRunException(Code.START_FAILED, "Cannot create the run directory: " + e.getMessage(), e);
        }
        try {
            Path candidate = runDir.resolve("candidate.py");
            try {
                Files.writeString(candidate, source);
            } catch (IOException e) {
                throw new ScriptRunException(Code.START_FAILED,
                        "Cannot write the candidate script: " + e.getMessage(), e);
            }
            return execute("static check",
                    java.util.List.of(props.python(), scripts.resolve(CHECK_SCRIPT).toString(),
                            "--source", candidate.toString()),
                    runDir);
        } finally {
            deleteQuietly(runDir);
        }
    }

    private String execute(ParseGroup group, Path workbook, Path scripts, Path runDir) {
        return execute(group + " parser",
                java.util.List.of(props.python(), scripts.resolve(ENTRY_SCRIPT).toString(),
                        "--group", group.code(), "--workbook", workbook.toString()),
                runDir);
    }

    private String execute(String label, java.util.List<String> command, Path runDir) {
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(runDir.toFile());
        applyEnvironment(pb.environment(), runDir);

        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            throw new ScriptRunException(Code.START_FAILED,
                    "Cannot start '" + props.python() + "': " + e.getMessage(), e);
        }
        try {
            process.getOutputStream().close(); // the script reads no stdin
        } catch (IOException ignored) {
            // the process may already be gone
        }

        StreamCollector out = new StreamCollector(process.getInputStream(), maxStdoutBytes, process);
        StreamCollector err = new StreamCollector(process.getErrorStream(), MAX_STDERR_BYTES, null);
        Thread outThread = startDaemon(out, "gdrive-script-out");
        Thread errThread = startDaemon(err, "gdrive-script-err");

        Duration timeout = props.scriptTimeout();
        boolean finished;
        try {
            finished = process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            killTree(process);
            Thread.currentThread().interrupt();
            throw new ScriptRunException(Code.CRASH, "Interrupted while running the " + label, e);
        }
        if (!finished) {
            killTree(process);
        }
        join(outThread);
        join(errThread);

        if (out.overflow()) {
            killTree(process);
            throw new ScriptRunException(Code.OUTPUT_TOO_LARGE,
                    label + " printed more than " + maxStdoutBytes + " bytes");
        }
        if (!finished) {
            throw new ScriptRunException(Code.TIMEOUT,
                    label + " did not finish within " + timeout.toMillis() + " ms");
        }
        int exit = process.exitValue();
        if (exit != 0) {
            throw new ScriptRunException(Code.CRASH,
                    label + " exited with code " + exit + ": " + err.text().strip());
        }
        return out.text();
    }

    private static void applyEnvironment(Map<String, String> env, Path runDir) {
        String path = System.getenv("PATH");
        String home = System.getenv("HOME"); // kept so that user-site packages (openpyxl) are found
        env.clear(); // drops proxy variables, credentials and everything else inherited
        env.put("PATH", path != null ? path : "/usr/local/bin:/usr/bin:/bin");
        if (home != null) {
            env.put("HOME", home);
        }
        env.put("TMPDIR", runDir.toString());
        env.put("LANG", "C.UTF-8");
        env.put("PYTHONIOENCODING", "utf-8");
        env.put("PYTHONDONTWRITEBYTECODE", "1");
        env.put("NO_PROXY", "*");
        env.put("no_proxy", "*");
    }

    // ------------------------------------------------------------------ scripts

    /** The directory with the scripts; extracts them from the classpath on first call. */
    synchronized Path scriptsDir() {
        if (fixedScriptsDir != null) {
            return fixedScriptsDir;
        }
        if (extractedDir != null && Files.exists(extractedDir.resolve(ENTRY_SCRIPT))) {
            return extractedDir;
        }
        String location = props.scriptsDir();
        if (!location.contains(":")) { // plain filesystem path
            return Path.of(location);
        }
        Path dir = null;
        try {
            Resource[] scripts = new PathMatchingResourcePatternResolver()
                    .getResources(location.replaceAll("/+$", "") + "/*.py");
            if (scripts.length == 0) {
                throw new IllegalStateException("No parser scripts at " + location);
            }
            dir = Files.createTempDirectory("gdrive-parsers-");
            for (Resource script : scripts) {
                try (InputStream in = script.getInputStream()) {
                    Files.copy(in, dir.resolve(script.getFilename()));
                }
            }
            if (!Files.exists(dir.resolve(ENTRY_SCRIPT))) {
                throw new IllegalStateException(ENTRY_SCRIPT + " is missing at " + location);
            }
        } catch (IOException | RuntimeException e) {
            if (dir != null) {
                deleteQuietly(dir);
            }
            if (e instanceof IllegalStateException ise) {
                throw new ScriptRunException(Code.START_FAILED, ise.getMessage(), ise);
            }
            throw new ScriptRunException(Code.START_FAILED, "Cannot extract parser scripts: " + e.getMessage(), e);
        }
        extractedDir = dir;
        log.info("Gdrive import parser scripts extracted to {}", dir);
        return dir;
    }

    @PreDestroy
    synchronized void cleanup() {
        if (extractedDir != null) {
            deleteQuietly(extractedDir);
            extractedDir = null;
        }
    }

    // ------------------------------------------------------------------ helpers

    private static Thread startDaemon(Runnable task, String name) {
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void join(Thread t) {
        try {
            t.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void killTree(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    private static void deleteQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                    // best effort
                }
            });
        } catch (IOException ignored) {
            // best effort
        }
    }

    /** Reads a stream up to {@code limit} bytes, then drops the rest; kills {@code killOnOverflow}. */
    private static final class StreamCollector implements Runnable {
        private final InputStream in;
        private final long limit;
        private final Process killOnOverflow;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean overflow;

        StreamCollector(InputStream in, long limit, Process killOnOverflow) {
            this.in = in;
            this.limit = limit;
            this.killOnOverflow = killOnOverflow;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try {
                int n;
                while ((n = in.read(chunk)) != -1) {
                    long room = limit - buffer.size();
                    if (n > room) {
                        buffer.write(chunk, 0, (int) room);
                        if (killOnOverflow != null) {
                            overflow = true;
                            killTree(killOnOverflow);
                            return;
                        }
                        // stderr: keep draining so the child never blocks on a full pipe
                        while (in.read(chunk) != -1) {
                            // discard
                        }
                        return;
                    }
                    buffer.write(chunk, 0, n);
                }
            } catch (IOException ignored) {
                // the stream closes when the process is killed
            }
        }

        boolean overflow() {
            return overflow;
        }

        String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}
