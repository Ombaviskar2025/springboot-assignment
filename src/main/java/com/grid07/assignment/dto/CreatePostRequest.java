package com.grid07.assignment.dto;

import com.grid07.assignment.entity.Post;
import lombok.Data;

@Data
public class CreatePostRequest {
    private Long authorId;
    private Post.AuthorType authorType;
    private String content;
}
