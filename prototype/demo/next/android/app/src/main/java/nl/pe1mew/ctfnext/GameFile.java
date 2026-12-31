package nl.pe1mew.ctfnext;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

/**
 * The file in which a phone keeps its game. It is replaced in one step: a change counts only once it is on the disk and was read
 * back. If saving fails, nothing has changed.
 *
 * Only the very last step is different: if the folder can't be written to the disk, there is an error but the change stands.
 */
final class GameFile {
    /** The phone could not save. Not an IOException: those mean that the card must be tapped again. */
    public static final class StorageException extends RuntimeException {
        StorageException(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final File file;
    private boolean left;

    GameFile(File file) {
        this.file = file;
    }

    String read() throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /** before: what the file must hold now, or null if there must be no file. done: as soon as the change stands. */
    void replace(String before, String text, Runnable done) {
        if (left) {  // a hand-in or tap that was still busy must not change the next game
            throw new StorageException("the player left this game", null);
        }
        if (before == null && file.exists()) {
            throw new StorageException("there is already a game in this file", null);
        }
        try {
            if (before != null && !read().equals(before)) {
                throw new IOException("something else changed the file");
            }
            put(text);
            done.run();
            syncFolder();
        } catch (IOException e) {
            throw new StorageException("the phone could not save", e);
        }
    }

    /** End this game: only this text stays, in the file kept; null is nothing. If this fails, the game is still there. */
    void leave(File kept, String text) {
        try {
            if (text != null) {
                GameFile left = new GameFile(kept);
                left.put(text);
                left.syncFolder();
            }
            Files.deleteIfExists(temporary().toPath());
            Files.delete(file.toPath());
            left = true;
        } catch (IOException e) {
            throw new StorageException("the phone could not leave the game", e);
        }
        try {
            syncFolder();
        } catch (IOException e) {
            // It is gone for this app. At worst a power cut brings it back, and then the player leaves once more.
        }
    }

    private void put(String text) throws IOException {
        File temporary = temporary();
        try {
            try (FileOutputStream out = new FileOutputStream(temporary)) {
                out.write(text.getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!new GameFile(temporary).read().equals(text)) {
                throw new IOException("the file could not be read back");
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            temporary.delete();  // there can be keys in it (J7)
            throw e;
        }
    }

    private File temporary() {
        return new File(file.getPath() + ".tmp");
    }

    /** Otherwise a power cut could still bring the old file back. */
    private void syncFolder() throws IOException {
        try (FileChannel folder = FileChannel.open(file.getAbsoluteFile().getParentFile().toPath(), StandardOpenOption.READ)) {
            folder.force(true);
        }
    }
}
