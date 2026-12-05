import javax.tools.*;
import java.io.*;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

/** Компилирует все Android-исходники в память и сообщает ошибки; файлы не пишет. */
public final class CompileAllRunner {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        List<Path> sources = new ArrayList<>();
        Files.walk(root.resolve("app/src")).filter(p -> p.toString().endsWith(".java")).forEach(sources::add);
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diag = new DiagnosticCollector<>();
        StandardJavaFileManager std = compiler.getStandardFileManager(diag, null, null);
        JavaFileManager mem = new ForwardingJavaFileManager<StandardJavaFileManager>(std) {
            @Override
            public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                       JavaFileObject.Kind kind, FileObject sibling) {
                return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + ".class"), kind) {
                    @Override
                    public OutputStream openOutputStream() { return new ByteArrayOutputStream(); }
                };
            }
        };
        List<String> options = Arrays.asList("-source", "8", "-target", "8", "-encoding", "UTF-8",
                "-bootclasspath", root.resolve("tools/platform/android.jar").toString());
        boolean okay = compiler.getTask(null, mem, diag, options, null,
                std.getJavaFileObjectsFromPaths(sources)).call();
        int errors = 0;
        for (Diagnostic<? extends JavaFileObject> d : diag.getDiagnostics()) {
            if (d.getKind() == Diagnostic.Kind.ERROR) {
                errors++;
                if (errors <= 30) System.err.println(d.getKind() + ": " + d.getMessage(null));
            }
        }
        System.out.println("SOURCES " + sources.size() + " ERRORS " + errors);
        System.exit(okay && errors == 0 ? 0 : 1);
    }
}
