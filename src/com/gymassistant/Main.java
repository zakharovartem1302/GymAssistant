package com.gymassistant;

import com.gymassistant.db.Database;
import com.gymassistant.web.ApiHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.Executors;

/**
 * Entry point for GymAssistant (Java Basic University Project).
 */
public class Main {

    public static void main(String[] args) throws Exception {
        int port = 8080;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.trim().isEmpty()) {
            try { port = Integer.parseInt(envPort.trim()); } catch (NumberFormatException ignored) {}
        }
        if (args.length > 0) {
            try { port = Integer.parseInt(args[0]); } catch (NumberFormatException ignored) {}
        }

        File dataDir = new File("data");
        if (!dataDir.exists()) {
            dataDir.mkdirs();
        }
        String dbPath = new File(dataDir, "gymassistant").getAbsolutePath();
        Database db = new Database(dbPath);
        db.init();

        Path webRoot = Paths.get("web").toAbsolutePath().normalize();
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (java.net.BindException be) {
            System.err.println("ERROR: Port " + port + " is already in use (GymAssistant may already be running!).");
            System.err.println("Open http://localhost:" + port + " or close the previous window first.");
            return;
        }
        server.createContext("/", new ApiHandler(db, webRoot));
        server.setExecutor(Executors.newFixedThreadPool(12));
        server.start();

        String localIp = "localhost";
        try {
            localIp = java.net.InetAddress.getLocalHost().getHostAddress();
        } catch (Exception ignored) {}

        System.out.println("===================================================");
        System.out.println("  GymAssistant started successfully!");
        System.out.println("  PC browser:      http://localhost:" + port);
        System.out.println("  Phone (Wi-Fi):   http://" + localIp + ":" + port);
        System.out.println("  Database (H2):   " + dbPath + ".mv.db");
        System.out.println("  Admin login:     admin / admin123");
        System.out.println("  Demo user:       student / student123");
        System.out.println("===================================================");
    }
}
