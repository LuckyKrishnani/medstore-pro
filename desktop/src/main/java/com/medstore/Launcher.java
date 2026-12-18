package com.medstore;

/**
 * Launcher entry point — required when packaging JavaFX in a fat JAR.
 * JavaFX's module system check fails if the main class extends Application
 * directly. This plain class delegates to MainApp and bypasses that check.
 */
public class Launcher {
    public static void main(String[] args) {
        MainApp.main(args);
    }
}
