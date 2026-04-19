package com.grid07.assignment.controller;

import com.grid07.assignment.dto.ApiResponse;
import com.grid07.assignment.entity.Bot;
import com.grid07.assignment.entity.User;
import com.grid07.assignment.repository.BotRepository;
import com.grid07.assignment.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class UserController {

    private final UserRepository userRepository;
    private final BotRepository  botRepository;

    // ── Users ──────────────────────────────────────────
    @PostMapping("/users")
    public ResponseEntity<ApiResponse<User>> createUser(@RequestBody User user) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(userRepository.save(user)));
    }

    @GetMapping("/users")
    public ResponseEntity<ApiResponse<List<User>>> listUsers() {
        return ResponseEntity.ok(ApiResponse.ok(userRepository.findAll()));
    }

    // ── Bots ───────────────────────────────────────────
    @PostMapping("/bots")
    public ResponseEntity<ApiResponse<Bot>> createBot(@RequestBody Bot bot) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(botRepository.save(bot)));
    }

    @GetMapping("/bots")
    public ResponseEntity<ApiResponse<List<Bot>>> listBots() {
        return ResponseEntity.ok(ApiResponse.ok(botRepository.findAll()));
    }
}
