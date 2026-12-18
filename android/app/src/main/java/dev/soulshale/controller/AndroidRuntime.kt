package dev.soulshale.controller

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

/**
 * Prepares what the server needs to run Paper/Spigot plugins on the Open Bukkit Layer:
 *
 * - unpacks the Android Java runtime (Termux OpenJDK 25, `assets/jre/`) into `filesDir/jre/`;
 * - links the runtime's native libraries (shipped in the APK's `jniLibs`, extracted to
 *   `nativeLibraryDir`) into `filesDir/jre/lib/` and `filesDir/jre/lib/server/libjvm.so`:
 *   apps targeting Android 10+ may only load code from the APK, not from their writable folders;
 * - installs the layer's Java files (`assets/openbukkit/`) into `<server>/plugins/openbukkit/`
 *   and puts the Android build of `libopenbukkit_jvm.so` next to them (loaded from
 *   `nativeLibraryDir`, see `SOULSHALE_NATIVE_LIB_DIR`).
 */
object AndroidRuntime {
    // The modules image is stored in assets as `lib/modules.part-NN` pieces (each below
    // GitHub's 100 MB file limit) and joined back into `lib/modules` after unpacking.
    private const val JRE_MARKER_VERSION = "termux-openjdk-25.0.5.1-2"
    private const val LAYER_VERSION = "0.1.37"

    /** The Java home of the unpacked runtime. */
    fun jreHome(context: Context): File = File(context.filesDir, "jre")

    /** Unpacks the runtime and the layer if needed; returns the Java home. */
    fun prepare(context: Context, serverDir: File): File {
        val jre = prepareJre(context)
        prepareLayer(context, serverDir)
        return jre
    }

    private fun prepareJre(context: Context): File {
        val jre = jreHome(context)
        val marker = File(jre, ".pack-version")
        val modules = File(jre, "lib/modules")
        val current = try {
            marker.readText().trim()
        } catch (_: Exception) {
            ""
        }
        if (current != JRE_MARKER_VERSION || !modules.isFile) {
            if (jre.exists()) jre.deleteRecursively()
            jre.mkdirs()
            copyAssetDir(context, "jre", jre)
            joinModuleParts(jre)
            marker.writeText(JRE_MARKER_VERSION)
        }
        linkNativeLibs(jre, File(context.applicationInfo.nativeLibraryDir))
        return jre
    }

    private fun joinModuleParts(jre: File) {
        val lib = File(jre, "lib")
        val parts = lib.listFiles { file ->
            file.isFile && file.name.startsWith("modules.part-")
        }?.sortedBy { it.name } ?: return
        if (parts.isEmpty()) return
        val modules = File(lib, "modules")
        modules.outputStream().buffered(1 shl 20).use { out ->
            for (part in parts) {
                part.inputStream().buffered(1 shl 20).use { it.copyTo(out) }
            }
        }
        if (modules.length() == 0L) {
            modules.delete()
            error("failed to assemble the Java runtime modules image")
        }
        for (part in parts) part.delete()
    }

    private fun prepareLayer(context: Context, serverDir: File) {
        val layerDir = File(serverDir, "plugins/openbukkit")
        val manifest = File(layerDir, "plugin.toml")
        val installed = try {
            manifest.isFile && manifest.readText().contains("version = \"$LAYER_VERSION\"")
        } catch (_: Exception) {
            false
        }
        if (!installed) {
            layerDir.mkdirs()
            copyAssetDir(context, "openbukkit", layerDir)
        }
        val native = File(context.applicationInfo.nativeLibraryDir, "libopenbukkit_jvm.so")
        val copy = File(layerDir, "libopenbukkit_jvm.so")
        val marker = File(layerDir, ".libopenbukkit.sha256")
        val digest = sha256(native)
        val stamped = try {
            marker.readText().trim()
        } catch (_: Exception) {
            ""
        }
        if (!copy.isFile || copy.length() != native.length() || digest.isEmpty() || stamped != digest) {
            native.copyTo(copy, overwrite = true)
            marker.writeText(digest)
        }
    }

    private fun sha256(file: File): String = try {
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        ""
    }

    private fun linkNativeLibs(jre: File, nativeDir: File) {
        val libDir = File(jre, "lib")
        val serverDir = File(libDir, "server")
        libDir.mkdirs()
        serverDir.mkdirs()
        val names = nativeDir.listFiles()?.map { it.name } ?: emptyList()
        for (name in names) {
            if (!name.startsWith("lib") || !name.endsWith(".so")) continue
            if (name == "libsoulshale.so" || name == "libopenbukkit_jvm.so") continue
            ensureSymlink(File(libDir, name), File(nativeDir, name))
        }
        // libjvm.so itself has to be a real file at <jre>/lib/server/libjvm.so: HotSpot derives
        // java.home from the path the loader reports for it, and a symlink into the APK's
        // nativeLibraryDir would point at the APK's lib folder, not at the runtime.
        val libjvm = File(nativeDir, "libjvm.so")
        val jvmCopy = File(serverDir, "libjvm.so")
        val marker = File(serverDir, ".libjvm.sha256")
        val digest = sha256(libjvm)
        val stamped = try {
            marker.readText().trim()
        } catch (_: Exception) {
            ""
        }
        if (Files.isSymbolicLink(jvmCopy.toPath())) Files.deleteIfExists(jvmCopy.toPath())
        if (!jvmCopy.isFile || jvmCopy.length() != libjvm.length() || digest.isEmpty() || stamped != digest) {
            libjvm.copyTo(jvmCopy, overwrite = true)
            marker.writeText(digest)
        }
    }

    private fun ensureSymlink(link: File, target: File) {
        val linkPath = link.toPath()
        val targetPath = target.toPath()
        try {
            if (Files.isSymbolicLink(linkPath) && Files.readSymbolicLink(linkPath) == targetPath) return
        } catch (_: Exception) {
        }
        try {
            Files.deleteIfExists(linkPath)
        } catch (_: Exception) {
        }
        try {
            Files.createSymbolicLink(linkPath, targetPath)
        } catch (_: Exception) {
            // Last resort: a copy; on Android 10+ it may not be executable.
            try {
                target.copyTo(link, overwrite = true)
            } catch (_: Exception) {
            }
        }
    }

    private fun copyAssetDir(context: Context, assetPath: String, target: File) {
        val children = try {
            context.assets.list(assetPath)
        } catch (_: Exception) {
            null
        }
        if (children.isNullOrEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output, 1 shl 16)
                }
            }
            return
        }
        target.mkdirs()
        for (name in children) {
            copyAssetDir(context, "$assetPath/$name", File(target, name))
        }
    }
}
