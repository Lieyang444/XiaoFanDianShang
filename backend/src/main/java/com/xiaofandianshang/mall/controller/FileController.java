package com.xiaofandianshang.mall.controller;

import com.xiaofandianshang.mall.service.AvatarStorageService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/files")
@RequiredArgsConstructor
public class FileController {

    private final AvatarStorageService avatarStorageService;

    @GetMapping("/avatars/{name}")
    public ResponseEntity<org.springframework.core.io.Resource> getAvatar(@PathVariable String name,
                                                                          HttpServletResponse response) {
        AvatarStorageService.StoredAvatar stored = avatarStorageService.load(name);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "public, max-age=86400");
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(stored.contentType()))
                .body(stored.resource());
    }
}
