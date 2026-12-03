package com.talisik.reserba.security;

import org.springframework.stereotype.Component;

import com.google.firebase.FirebaseApp;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseAuthException;
import com.google.firebase.auth.FirebaseToken;
import com.talisik.reserba.ApiException;

@Component
public class FirebaseIdentityService {
    private final FirebaseAuth auth;

    public FirebaseIdentityService(FirebaseApp app) {
        this.auth = FirebaseAuth.getInstance(app);
    }

    public FirebaseToken verify(String idToken) {
        if (idToken == null || idToken.isBlank()) {
            throw ApiException.unauthorized("Please sign in with Firebase first.");
        }
        try {
            return auth.verifyIdToken(idToken);
        } catch (FirebaseAuthException e) {
            throw ApiException.unauthorized("Your Firebase session is invalid or expired. Please sign in again.");
        }
    }
}
