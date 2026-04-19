package com.grid07.assignment.dto;

import com.grid07.assignment.entity.Post;
import lombok.Data;

@Data
public class CreateCommentRequest {
    private Long authorId;
    private Post.AuthorType authorType;
    private String content;
    private Integer depthLevel;
    // Required when authorType=BOT so guardrails can check cooldown vs human author
    private Long humanAuthorId;
}
