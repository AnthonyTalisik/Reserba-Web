package com.talisik.reserba.controller;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.talisik.reserba.model.Requests;
import com.talisik.reserba.model.User;
import com.talisik.reserba.model.UserDto;
import com.talisik.reserba.security.AuthInterceptor;
import com.talisik.reserba.security.FirebaseIdentityService;
import com.talisik.reserba.service.ReserbaService;

import jakarta.servlet.http.HttpServletRequest;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final ReserbaService service;
    private final FirebaseIdentityService identities;

    public AuthController(ReserbaService service, FirebaseIdentityService identities) {
        this.service = service;
        this.identities = identities;
    }

    /** Creates a PENDING account; an administrator verifies it before the user can log in. */
    @PostMapping("/register")
    public ResponseEntity<Map<String, String>> register(@RequestBody Requests.Register body,
                                                        HttpServletRequest request) {
        var firebaseUser = identities.verify(AuthInterceptor.bearer(request));
        service.register(body, firebaseUser.getUid(), firebaseUser.getEmail());
        return ResponseEntity.status(201).body(Map.of(
                "message", "Account created. An administrator will verify your ID before you can log in."));
    }

    @GetMapping("/me")
    public UserDto me(@RequestAttribute("user") User user) {
        return UserDto.of(user);
    }

    @PatchMapping("/me")
    public UserDto updateMe(@RequestAttribute("user") User user, @RequestBody Requests.ProfileUpdate body) {
        return UserDto.of(service.updateProfile(user, body));
    }

}
