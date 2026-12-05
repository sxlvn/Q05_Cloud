import javax.tools.*;
import java.io.*;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.file.*;
import java.util.*;

/**
 * Компилирует OTA-классы и тест в память и запускает их.
 * Нужен потому, что в текущем окружении дочерний Java-процесс не может
 * создавать файлы .class; тест не должен писать на диск.
 */
public final class InMemoryTestRunner {
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]);
        List<Path> sources = new ArrayList<>();
        sources.add(root.resolve("app/src/ru/europecar/warmcfg/ota/OtaException.java"));
        sources.add(root.resolve("app/src/ru/europecar/warmcfg/ota/OtaManifest.java"));
        sources.add(root.resolve("app/src/ru/europecar/warmcfg/ota/OtaPolicy.java"));
        sources.add(root.resolve("tests/OtaVerifierTest.java"));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diag = new DiagnosticCollector<>();
        StandardJavaFileManager std = compiler.getStandardFileManager(diag, null, null);
        Map<String, ByteArrayOutputStream> classes = new LinkedHashMap<>();
        JavaFileManager mem = new ForwardingJavaFileManager<StandardJavaFileManager>(std) {
            @Override
            public JavaFileObject getJavaFileForOutput(Location location, String className,
                                                       JavaFileObject.Kind kind, FileObject sibling) {
                return new SimpleJavaFileObject(URI.create("mem:///" + className.replace('.', '/') + ".class"), kind) {
                    @Override
                    public OutputStream openOutputStream() {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        classes.put(className, out);
                        return out;
                    }
                };
            }
        };
        List<String> options = Arrays.asList("-source", "8", "-target", "8", "-encoding", "UTF-8");
        boolean okay = compiler.getTask(null, mem, diag, options, null,
                std.getJavaFileObjectsFromPaths(sources)).call();
        if (!okay) {
            for (Diagnostic<? extends JavaFileObject> d : diag.getDiagnostics()) {
                System.err.println(d.getKind() + ": " + d.getMessage(null));
            }
            System.exit(2);
        }
        ClassLoader loader = new ClassLoader(InMemoryTestRunner.class.getClassLoader()) {
            @Override
            protected Class<?> findClass(String name) throws ClassNotFoundException {
                ByteArrayOutputStream out = classes.get(name);
                if (out == null) throw new ClassNotFoundException(name);
                byte[] b = out.toByteArray();
                return defineClass(name, b, 0, b.length);
            }
        };
        Class<?> test = Class.forName("ru.europecar.warmcfg.ota.OtaVerifierTest", true, loader);
        Method run = test.getMethod("run");
        Object result = run.invoke(null);
        int code = (Integer) result;
        System.out.println("EXIT " + code);
        System.exit(code);
    }
}
