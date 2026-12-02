package com.talisik.reserba.controller;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.talisik.reserba.model.User;
import com.talisik.reserba.model.UserDto;
import com.talisik.reserba.service.ReserbaService;

@RestController
@RequestMapping("/api")
public class BootstrapController {
    private final ReserbaService service;

    public BootstrapController(ReserbaService service) {
        this.service = service;
    }

    /** Initial app data, filtered according to the authenticated profile. */
    @GetMapping("/bootstrap")
    public Map<String, Object> bootstrap(@RequestAttribute("user") User user) {
        boolean admin = "ADMIN".equals(user.role);
        List<?> reservations = admin ? service.adminList(null, null, null) : service.mine(user);
        List<UserDto> users = admin
                ? service.pendingAccounts().stream().map(UserDto::of).toList()
                : List.of(UserDto.of(user));
        return Map.of(
                "rooms", service.rooms(),
                "reservations", reservations,
                "notifications", service.notificationsFor(user),
                "users", users,
                "blocks", admin ? service.blocks() : List.of());
    }
}
