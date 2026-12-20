package com.sebinis2011.chaldeatranslator.diagnostics;

interface IChaldeaDiagnostics {
    String collectRecentLogs(int maxLines, int appPid);
    int getShellUid();
}
