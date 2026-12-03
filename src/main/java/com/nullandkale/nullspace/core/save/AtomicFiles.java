package com.nullandkale.nullspace.core.save;

import java.io.IOException;
import java.nio.file.*;

import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinNT;

/** Replaces a durable file with its complete new version in one move, so a reader sees the old file or the new one, never part of either. */
public final class AtomicFiles
{
    /**
     * Moves {@code temporary} over {@code destination}. On Windows an ordinary replacing move is refused while any reader has the destination open, even one
     * that shares delete; the move here is a rename with POSIX semantics, which replaces the name at once while such a reader keeps the file it opened (every
     * reader of ours shares delete: Java's own opens, and the scripts' Read-SharedText and open_shared). A volume or a Windows that has no POSIX renames gets
     * the ordinary atomic move. A refused move fails at once, naming the file, and both copies stay as they were: nothing outside the game holds these files,
     * so a holder is a bug of ours (a reader without delete sharing) and must show itself.
     */
    public static void promote(Path temporary, Path destination) throws IOException
    {
        if (Platform.isWindows() && posixRename(temporary, destination))
            return;
        try
        {
            Files.move(temporary, destination, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        }
        catch (AccessDeniedException refused)
        {
            throw refusal(temporary, destination, refused);
        }
    }

    /** The failure for a replacing move Windows refused: something holds {@code destination} open without delete sharing. */
    public static AccessDeniedException refusal(Path temporary, Path destination, Exception cause)
    {
        var failure = new AccessDeniedException(destination.toString(), temporary.toString(), "the move replacing it was refused: a reader holds it open without delete sharing");
        failure.initCause(cause);
        return failure;
    }

    private static final int DELETE = 0x00010000, SHARE_ALL = WinNT.FILE_SHARE_READ | WinNT.FILE_SHARE_WRITE | WinNT.FILE_SHARE_DELETE;
    private static final int FILE_RENAME_INFO_EX = 22, REPLACE_IF_EXISTS = 0x1, POSIX_SEMANTICS = 0x2;
    private static final int ERROR_FILE_NOT_FOUND = 2, ERROR_PATH_NOT_FOUND = 3, ERROR_ACCESS_DENIED = 5, ERROR_SHARING_VIOLATION = 32, ERROR_NOT_SUPPORTED = 50, ERROR_INVALID_PARAMETER = 87;

    /** Renames with POSIX semantics, replacing {@code destination}; false when the volume or Windows does not support it (the caller moves the ordinary way). */
    private static boolean posixRename(Path temporary, Path destination) throws IOException
    {
        var kernel = Kernel32.INSTANCE;
        var handle = kernel.CreateFile(temporary.toAbsolutePath().toString(), DELETE, SHARE_ALL, null, WinNT.OPEN_EXISTING, WinNT.FILE_ATTRIBUTE_NORMAL, null);
        if (WinBase.INVALID_HANDLE_VALUE.equals(handle))
        {
            int error = kernel.GetLastError();
            if (error == ERROR_FILE_NOT_FOUND || error == ERROR_PATH_NOT_FOUND)
                throw new NoSuchFileException(temporary.toString());
            throw new IOException("Could not open " + temporary + " to move it over " + destination + " (Windows error " + error + ")");
        }
        try
        {
            // FILE_RENAME_INFO: the flags, the root directory handle (aligned to a pointer), the name's length in bytes, then the name in UTF-16.
            String name = destination.toAbsolutePath().toString();
            int root = Native.POINTER_SIZE, length = root + Native.POINTER_SIZE, text = length + 4;
            var info = new Memory(Math.max(text + 2L * name.length() + 2, text + Native.POINTER_SIZE));
            info.clear();
            info.setInt(0, REPLACE_IF_EXISTS | POSIX_SEMANTICS);
            info.setInt(length, 2 * name.length());
            info.setWideString(text, name);
            if (kernel.SetFileInformationByHandle(handle, FILE_RENAME_INFO_EX, info, new WinDef.DWORD(info.size())))
                return true;
            int error = kernel.GetLastError();
            if (error == ERROR_INVALID_PARAMETER || error == ERROR_NOT_SUPPORTED)
                return false;
            if (error == ERROR_ACCESS_DENIED || error == ERROR_SHARING_VIOLATION)
                throw refusal(temporary, destination, new IOException("Windows error " + error));
            throw new IOException("Could not move " + temporary + " over " + destination + " (Windows error " + error + ")");
        }
        finally
        {
            kernel.CloseHandle(handle);
        }
    }

    private AtomicFiles()
    {
    }
}
