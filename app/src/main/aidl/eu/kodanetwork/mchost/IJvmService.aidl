package eu.kodanetwork.mchost;

interface IJvmService {
    int startJvm(String libJvmPath, String jarPath, int ramMb, String mainClass, String workDir, boolean ultra);
    void killJvm();
    String getInitError();
    int getPid();
}
