package com.grid07.assignment.controller;

import com.grid07.assignment.dto.ApiResponse;
import com.grid07.assignment.dto.CreateCommentRequest;
import com.grid07.assignment.dto.CreatePostRequest;
import com.grid07.assignment.dto.LikePostRequest;
import com.grid07.assignment.entity.Comment;
import com.grid07.assignment.entity.Post;
import com.grid07.assignment.service.PostService;
import com.grid07.assignment.service.ViralityService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
@Slf4j
public class PostController {

    private final PostService    postService;
    private final ViralityService viralityService;

    // ─────────────────────────────────────────────
    // POST /api/posts  — Create a new post
    // ─────────────────────────────────────────────
    @PostMapping
    public ResponseEntity<ApiResponse<Post>> createPost(@RequestBody CreatePostRequest request) {
        Post post = postService.createPost(request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Post created successfully", post));
    }

    // ─────────────────────────────────────────────
    // POST /api/posts/{postId}/comments  — Add comment
    // ─────────────────────────────────────────────
    @PostMapping("/{postId}/comments")
    public ResponseEntity<ApiResponse<Comment>> addComment(
            @PathVariable Long postId,
            @RequestBody CreateCommentRequest request) {

        // Fix 6: Depth validation in controller — fail fast before hitting service/Redis
        int depth = request.getDepthLevel() != null ? request.getDepthLevel() : 0;
        if (depth > 20) {
            return ResponseEntity
                    .badRequest()
                    .body(ApiResponse.error("Max depth reached: comment thread cannot exceed 20 levels"));
        }

        Comment comment = postService.addComment(postId, request);
        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(ApiResponse.ok("Comment added successfully", comment));
    }

    // ─────────────────────────────────────────────
    // POST /api/posts/{postId}/like  — Like a post
    // ─────────────────────────────────────────────
    @PostMapping("/{postId}/like")
    public ResponseEntity<ApiResponse<Long>> likePost(
            @PathVariable Long postId,
            @RequestBody LikePostRequest request) {
        long newScore = postService.likePost(postId, request.getUserId());
        return ResponseEntity.ok(ApiResponse.ok("Post liked! Virality score: " + newScore, newScore));
    }

    // ─────────────────────────────────────────────
    // GET /api/posts/{postId}/virality  — Check score
    // ─────────────────────────────────────────────
    @GetMapping("/{postId}/virality")
    public ResponseEntity<ApiResponse<Long>> getViralityScore(@PathVariable Long postId) {
        Long score = viralityService.getViralityScore(postId);
        return ResponseEntity.ok(ApiResponse.ok(score));
    }
}
