package com.talisik.reserba.controller;

import java.util.Map;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.google.cloud.firestore.Firestore;

@RestController
@RequestMapping("/api")
public class HealthController {
    private final Firestore firestore;
    private final String projectId;

    public HealthController(Firestore firestore,
                            @Value("${firebase.project-id:reserba-web}") String projectId) {
        this.firestore = firestore;
        this.projectId = projectId;
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/health/firebase")
    public Map<String, String> firebaseHealth() throws Exception {
        firestore.collection("users").limit(1).get().get(10, TimeUnit.SECONDS);
        return Map.of("status", "connected", "projectId", projectId);
    }
}