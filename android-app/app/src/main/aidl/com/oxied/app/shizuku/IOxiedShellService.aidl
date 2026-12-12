package com.oxied.app.shizuku;

interface IOxiedShellService {
    void destroy() = 16777114;
    String execCommand(in String[] args) = 1;
}
