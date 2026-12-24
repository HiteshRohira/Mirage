package tv.glass.launcher;

import android.os.Build;
import android.system.ErrnoException;
import android.system.Os;
import android.system.StructStat;
import java.io.File;

/** Identity of a small state file at one moment, so a parsed copy can be
 *  reused until the file is replaced, also by another process. One stat call. */
final class FileStamp {
    /** Files are always read fresh for this long after a write, in case two
     *  writes are too close together for the timestamps to tell apart. */
    static final long SETTLE_MS = 3_000;

    private final long device, inode, size, modifiedMs, modifiedNs;

    FileStamp(long device, long inode, long size, long modifiedMs, long modifiedNs) {
        this.device = device; this.inode = inode; this.size = size;
        this.modifiedMs = modifiedMs; this.modifiedNs = modifiedNs;
    }

    /** Null when the file does not exist or cannot be read. */
    static FileStamp of(File file) {
        try {
            StructStat s = Os.stat(file.getPath());
            long ns = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1 ? s.st_mtim.tv_nsec : 0;
            return new FileStamp(s.st_dev, s.st_ino, s.st_size, s.st_mtime * 1000 + ns / 1_000_000, ns);
        } catch (ErrnoException e) {
            return null;
        }
    }

    boolean same(FileStamp o) {
        return o != null && device == o.device && inode == o.inode && size == o.size
                && modifiedMs == o.modifiedMs && modifiedNs == o.modifiedNs;
    }

    /** Old enough at {@code nowMs} (wall clock) that any later write must
     *  change this stamp. False if the clock is behind the file. */
    boolean settled(long nowMs) { return nowMs - modifiedMs > SETTLE_MS; }
}
