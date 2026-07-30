// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Durable file write: stage the bytes in a temp sibling, then atomically move it over the target, so a torn
 * write never leaves a half-written file on disk (a reader would see a missing tail as silent defaults, a
 * mid-value byte as a wrong value). Falls back to a replacing move on a store without atomic-move support.
 */
public final class AtomicFileWrite {
    private AtomicFileWrite() {}

    public static void write(Path file, byte[] bytes) throws IOException {
        Path parent = file.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temp, bytes);
        try {
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING); // a store without atomic-move support
        }
    }
}
