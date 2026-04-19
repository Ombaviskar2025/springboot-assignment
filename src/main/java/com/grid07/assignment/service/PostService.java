package com.grid07.assignment.service;

import com.grid07.assignment.dto.CreateCommentRequest;
import com.grid07.assignment.dto.CreatePostRequest;
import com.grid07.assignment.entity.Bot;
import com.grid07.assignment.entity.Comment;
import com.grid07.assignment.entity.Post;
import com.grid07.assignment.repository.BotRepository;
import com.grid07.assignment.repository.CommentRepository;
import com.grid07.assignment.repository.PostRepository;
import com.grid07.assignment.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
@Slf4j
public class PostService {

    private final PostRepository       postRepository;
    private final CommentRepository    commentRepository;
    private final UserRepository       userRepository;
    private final BotRepository        botRepository;
    private final ViralityService      viralityService;
    private final GuardrailService     guardrailService;
    private final NotificationService  notificationService;

    // ──────────────────────────────────────────────────────────────
    // Create Post
    // ──────────────────────────────────────────────────────────────

    @Transactional
    public Post createPost(CreatePostRequest req) {
        // Validate author exists
        validateAuthor(req.getAuthorId(), req.getAuthorType());

        Post post = Post.builder()
                .authorId(req.getAuthorId())
                .authorType(req.getAuthorType())
                .content(req.getContent())
                .build();

        return postRepository.save(post);
    }

    // ──────────────────────────────────────────────────────────────
    // Add Comment
    // ──────────────────────────────────────────────────────────────

    @Transactional
    public Comment addComment(Long postId, CreateCommentRequest req) {
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found: " + postId));

        int depth = req.getDepthLevel() != null ? req.getDepthLevel() : 0;

        // Fix 5: Explicit bot vs human branch for virality scoring
        if (req.getAuthorType() == Post.AuthorType.BOT) {
            // BOT → +1 virality
            return handleBotComment(post, req, depth);
        } else {
            // HUMAN → +50 virality
            return handleHumanComment(post, req, depth);
        }
    }

    private Comment handleBotComment(Post post, CreateCommentRequest req, int depth) {
        Long botId    = req.getAuthorId();
        Long humanId  = req.getHumanAuthorId();

        if (humanId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "humanAuthorId is required when authorType=BOT");
        }

        // ── Run ALL guardrails atomically ──
        GuardrailService.GuardrailResult result =
                guardrailService.checkAndAcquireBotSlot(post.getId(), botId, humanId, depth);

        if (!result.allowed()) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, result.reason());
        }

        // Guardrails passed → persist to PostgreSQL
        Comment comment = commentRepository.save(buildComment(post, req, depth));

        // Update virality (+1 for bot reply)
        viralityService.incrementViralityScore(post.getId(), ViralityService.InteractionType.BOT_REPLY);

        // Trigger notification pipeline
        Bot bot = botRepository.findById(botId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bot not found: " + botId));
        notificationService.handleBotInteraction(humanId, botId, bot.getName(), post.getId());

        return comment;
    }

    private Comment handleHumanComment(Post post, CreateCommentRequest req, int depth) {
        Comment comment = commentRepository.save(buildComment(post, req, depth));

        // Update virality (+50 for human comment)
        viralityService.incrementViralityScore(post.getId(), ViralityService.InteractionType.HUMAN_COMMENT);

        return comment;
    }

    private Comment buildComment(Post post, CreateCommentRequest req, int depth) {
        return Comment.builder()
                .post(post)
                .authorId(req.getAuthorId())
                .authorType(req.getAuthorType())
                .content(req.getContent())
                .depthLevel(depth)
                .build();
    }

    // ──────────────────────────────────────────────────────────────
    // Like Post
    // ──────────────────────────────────────────────────────────────

    @Transactional
    public long likePost(Long postId, Long userId) {
        // Validate post exists
        if (!postRepository.existsById(postId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found: " + postId);
        }
        // Validate user exists
        if (!userRepository.existsById(userId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + userId);
        }

        // Update virality (+20 for human like)
        Long score = viralityService.incrementViralityScore(postId, ViralityService.InteractionType.HUMAN_LIKE);
        log.info("User {} liked post {}. New virality score: {}", userId, postId, score);
        return score;
    }

    // ──────────────────────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────────────────────

    private void validateAuthor(Long authorId, Post.AuthorType type) {
        if (type == Post.AuthorType.USER) {
            if (!userRepository.existsById(authorId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + authorId);
            }
        } else {
            if (!botRepository.existsById(authorId)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Bot not found: " + authorId);
            }
        }
    }
}
