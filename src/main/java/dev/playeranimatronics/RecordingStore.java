package dev.playeranimatronics;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

final class RecordingStore {

    static final Pattern VALID_NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    private final Path dir;

    RecordingStore(Path dir) {
        this.dir = dir.toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.dir);
        } catch (IOException ignored) {}
    }

    private Path file(String name) { return dir.resolve(name + ".rec"); }

    boolean exists(String name) { return Files.isRegularFile(file(name)); }

    void save(Recording r) throws IOException { r.write(file(r.name)); }

    Recording load(String name) throws IOException { return Recording.read(name, file(name)); }

    boolean delete(String name) {
        try {
            return Files.deleteIfExists(file(name));
        } catch (IOException e) {
            return false;
        }
    }

    List<String> names() {
        try (Stream<Path> st = Files.list(dir)) {
            return st.map(p -> p.getFileName().toString())
                    .filter(n -> n.endsWith(".rec"))
                    .map(n -> n.substring(0, n.length() - 4))
                    .sorted().toList();
        } catch (IOException e) {
            return List.of();
        }
    }
}
