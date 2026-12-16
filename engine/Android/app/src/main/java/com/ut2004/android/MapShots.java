package com.ut2004.android;

import android.content.Context;

import java.io.File;

/**
 * Where the console menu keeps the pictures of the maps: the engine ({@link GameActivity#nativeExportTexture}) decodes
 * the Screenshot of a map's LevelSummary to a BMP there, once per map.
 */
final class MapShots {
    static File cacheFile(Context context, String map) {
        File root = context.getExternalCacheDir() != null ? context.getExternalCacheDir() : context.getCacheDir();
        File dir = new File(root, "mapshots");
        dir.mkdirs();
        return new File(dir, map + ".bmp");
    }
}
