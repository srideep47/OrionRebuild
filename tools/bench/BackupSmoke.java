import com.legion.orion.rebuild.workspace.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import kotlin.coroutines.*;

/** Android ART smoke test using the installed debug APK, synthetic files only. */
public final class BackupSmoke implements Continuation<Object> {
    public CoroutineContext getContext() { return EmptyCoroutineContext.INSTANCE; }
    public void resumeWith(Object result) { throw new AssertionError("Unexpected asynchronous operation"); }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Paths.get(args[0]), "backup-smoke-");
        try {
            Path project = Files.createDirectory(root.resolve("source"));
            Path copy = Files.createDirectory(root.resolve("copy"));
            Files.createDirectories(project.resolve(".git/objects"));
            Files.write(project.resolve(".env"), new byte[]{1, 2, 3});
            byte[] payload = new byte[2300000];
            new Random(42).nextBytes(payload);
            Path exe = Files.write(project.resolve("hello"), payload);
            if (!exe.toFile().setExecutable(true, true)) throw new AssertionError();
            Files.createSymbolicLink(project.resolve("link"), Paths.get("hello"));
            ProjectCommands cmds = new ProjectCommands("make", "./hello");
            ProjectBackup engine = ProjectBackup.INSTANCE;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            char[] passphrase = UUID.randomUUID().toString().toCharArray();
            BackupSmoke context = new BackupSmoke();
            long start = System.nanoTime();
            engine.save(new Project("fixture", "QA", project.toFile()), cmds, passphrase, out, context);
            long saved = System.nanoTime();
            Object actual = engine.restore(copy.toFile(), passphrase, new ByteArrayInputStream(out.toByteArray()), context);
            long restored = System.nanoTime();
            if (!cmds.equals(actual) || !Files.isExecutable(copy.resolve("hello")) ||
                !Files.isSymbolicLink(copy.resolve("link")) || !Files.isDirectory(copy.resolve(".git/objects")) ||
                !Arrays.equals(payload, Files.readAllBytes(copy.resolve("link"))) ||
                !Arrays.equals(new byte[]{1,2,3}, Files.readAllBytes(copy.resolve(".env")))) throw new AssertionError();
            System.out.println("PASS bytes=" + payload.length + " save_ms=" + (saved-start)/1000000 +
                " restore_ms=" + (restored-saved)/1000000 + " commands, executable, symlink, git, env, content");
        } finally {
            try (java.util.stream.Stream<Path> files = Files.walk(root)) {
                for (Path entry : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) Files.delete(entry);
            }
        }
    }
}
