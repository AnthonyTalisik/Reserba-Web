package com.talisik.reserba.config;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.google.auth.oauth2.GoogleCredentials;
import com.google.cloud.firestore.Firestore;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.cloud.FirestoreClient;

@Configuration
public class FirebaseAdminConfig {
    @Bean
    public FirebaseApp firebaseApp(@Value("${firebase.project-id:reserba-web}") String projectId) throws IOException {
        return FirebaseApp.getApps().stream()
                .filter(app -> FirebaseApp.DEFAULT_APP_NAME.equals(app.getName()))
                .findFirst()
                .orElseGet(() -> {
                    try {
                        FirebaseOptions options = FirebaseOptions.builder()
                                .setCredentials(GoogleCredentials.getApplicationDefault())
                                .setProjectId(projectId)
                                .build();
                        return FirebaseApp.initializeApp(options);
                    } catch (IOException e) {
                        throw new IllegalStateException("Could not initialize Firebase Admin SDK. Check GOOGLE_APPLICATION_CREDENTIALS.", e);
                    }
                });
    }

    @Bean
    public Firestore firestore(FirebaseApp firebaseApp) {
        return FirestoreClient.getFirestore(firebaseApp);
    }
}