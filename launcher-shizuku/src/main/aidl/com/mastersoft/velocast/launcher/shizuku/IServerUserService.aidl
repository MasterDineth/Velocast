package com.mastersoft.velocast.launcher.shizuku;

interface IServerUserService {
    void destroy() = 16777114;

    int startServer(
        String bindAddress,
        int port,
        in byte[] pairingSecret,
        int logLevelOrdinal,
        int bitrateModeOrdinal,
        int sendBufferBytes
    ) = 1;

    void stopServer() = 2;

    boolean isServerRunning() = 3;

    String queryStatusLine() = 4;

    int getPid() = 5;

    int getUid() = 6;
}
