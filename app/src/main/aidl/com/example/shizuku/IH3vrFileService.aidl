package com.example.shizuku;

interface IH3vrFileService {
    void destroy();
    boolean exists(String path);
    boolean isDirectory(String path);
    long getFileSize(String path);
    String[] listEntries(String dirPath);
    byte[] readFileChunk(String path, long offset, int length);
    boolean writeFileChunk(String path, in byte[] data, boolean append);
    boolean stageWriteChunk(String stageId, in byte[] data, boolean append);
    String commitStagedFile(String stageId, String targetPath, long expectedSize, boolean requireGzip);
    boolean ensureParentDirs(String filePath);
    boolean makeWorldReadWrite(String filePath);
    boolean isPackageRunning(String packageName);
    boolean forceStopPackage(String packageName);
    String installApkFromTempPath(String tempApkPath);
}
