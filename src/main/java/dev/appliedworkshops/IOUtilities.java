package dev.appliedworkshops;
import com.mojang.logging.LogUtils;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CompletableFuture;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.world.level.saveddata.SavedData;

/** NeoForge has a class like this. Without it the game writes right over the old file, and a crash meanwhile would leave half a list of rooms, and nothing else. */
final class IOUtilities {
    private static final String UNFINISHED = ".appliedworkshops-tmp";

    private IOUtilities() {}

    /** At any moment there is either the old file or the new one, all of it. */
    static void writeNbtCompressed(CompoundTag tag, Path file) throws IOException {
        Path next = Files.createTempFile(file.getParent(), file.getFileName().toString(), UNFINISHED);
        try {
            try (var channel = FileChannel.open(next, StandardOpenOption.WRITE)) {
                var stream = new BufferedOutputStream(Channels.newOutputStream(channel)) {
                    @Override public void close() throws IOException { flush(); } // The channel has to stay open for the last step.
                };
                NbtIo.writeCompressed(tag, stream);
                stream.flush();
                channel.force(true);
            }
            try {
                Files.move(next, file, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(next);
        }
    }

    /** What a crash has left of those. */
    static void cleanUp(Path folder) throws IOException {
        try (var files = Files.newDirectoryStream(folder, "*" + UNFINISHED)) {
            for (Path file : files) Files.deleteIfExists(file);
        }
    }

    private static CompletableFuture<Void> writing = CompletableFuture.completedFuture(null);

    /** One after the other, and not on the thread of the server, which would have to wait for the disk. */
    static void withIOWorker(Runnable task) { writing = writing.thenRunAsync(task, Util.ioPool()); }

    static void waitUntilIOWorkerComplete() {
        writing.join();
        writing = CompletableFuture.completedFuture(null);
    }

    /** All that this mod keeps for a whole world. {@link MoveSaver} waits for it before that world is closed. */
    abstract static class Kept extends SavedData {
        @Override public void save(File file) {
            if (!isDirty()) return;
            var tag = new CompoundTag();
            tag.put("data", save(new CompoundTag()));
            NbtUtils.addCurrentDataVersion(tag);
            withIOWorker(() -> {
                try {
                    writeNbtCompressed(tag, file.toPath());
                } catch (IOException | RuntimeException ex) {
                    LogUtils.getLogger().error("Could not save {}", file, ex);
                }
            });
            setDirty(false);
        }
    }
}
