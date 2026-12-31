package com.xiaofandianshang.mall.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.xiaofandianshang.mall.config.GlobalExceptionHandler;
import com.xiaofandianshang.mall.dto.ReviewRequest;
import com.xiaofandianshang.mall.dto.ReviewResponse;
import com.xiaofandianshang.mall.security.UserPrincipal;
import com.xiaofandianshang.mall.service.BusinessException;
import com.xiaofandianshang.mall.service.ReviewImageStorageService;
import com.xiaofandianshang.mall.service.ReviewService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReviewControllerTest {

    private static final long USER_ID = 78L;
    private static final String IMG1 = "/api/files/reviews/00000000-0000-0000-0000-000000000001.png";

    private ReviewService reviewService;
    private ReviewImageStorageService reviewImageStorageService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        reviewService = mock(ReviewService.class);
        reviewImageStorageService = mock(ReviewImageStorageService.class);
        ReviewController controller = new ReviewController(reviewService, reviewImageStorageService);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        UserPrincipal principal = new UserPrincipal(USER_ID, "web_abc", null, "用户5678", "BUYER");
        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .setCustomArgumentResolvers(new HandlerMethodArgumentResolver() {
                    @Override
                    public boolean supportsParameter(MethodParameter parameter) {
                        return parameter.getParameterType() == UserPrincipal.class;
                    }

                    @Override
                    public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                                                  NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
                        return principal;
                    }
                })
                .build();
    }

    private ReviewResponse review() {
        return new ReviewResponse(900L, 300L, USER_ID, 13L, "北欧风陶瓷马克杯",
                "https://example.com/mug.png", 5, "质量很好", "用户5678", List.of(IMG1),
                LocalDateTime.parse("2026-12-31T18:00:00"));
    }

    @Test
    void productReviewListIsPublicAndContainsUserIdAndImages() throws Exception {
        when(reviewService.listByProduct(13L)).thenReturn(List.of(review()));

        mockMvc.perform(get("/api/products/13/reviews"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(900))
                .andExpect(jsonPath("$[0].userId").value(USER_ID))
                .andExpect(jsonPath("$[0].rating").value(5))
                .andExpect(jsonPath("$[0].images[0]").value(IMG1));
    }

    @Test
    void createReviewAcceptsImagesAndReturnsCreated() throws Exception {
        when(reviewService.create(eq(USER_ID), eq("ORD1"), any(ReviewRequest.class))).thenReturn(review());

        mockMvc.perform(post("/api/orders/ORD1/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":5,\"content\":\"质量很好\",\"images\":[\"" + IMG1 + "\"]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(900))
                .andExpect(jsonPath("$.userId").value(USER_ID))
                .andExpect(jsonPath("$.images[0]").value(IMG1));

        ArgumentCaptor<ReviewRequest> captor = ArgumentCaptor.forClass(ReviewRequest.class);
        verify(reviewService).create(eq(USER_ID), eq("ORD1"), captor.capture());
        assertEquals(5, captor.getValue().rating());
        assertEquals(List.of(IMG1), captor.getValue().images());
    }

    @Test
    void createReviewPropagatesDuplicateConflict() throws Exception {
        when(reviewService.create(eq(USER_ID), eq("ORD1"), any(ReviewRequest.class)))
                .thenThrow(BusinessException.of(HttpStatus.CONFLICT, "REVIEW_EXISTS", "该订单已评价"));

        mockMvc.perform(post("/api/orders/ORD1/reviews")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rating\":5}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REVIEW_EXISTS"));
    }

    @Test
    void uploadReviewImageReturnsCreatedUrl() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "a.png", "image/png", new byte[]{1, 2, 3});
        when(reviewImageStorageService.store(any())).thenReturn(IMG1);

        mockMvc.perform(multipart("/api/reviews/images").file(file))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.url").value(IMG1));
    }

    @Test
    void uploadReviewImageSurfacesFieldErrors() throws Exception {
        when(reviewImageStorageService.store(any())).thenThrow(BusinessException.withFields(
                HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", Map.of("file", "请选择图片文件")));

        mockMvc.perform(multipart("/api/reviews/images"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("INVALID_REQUEST"))
                .andExpect(jsonPath("$.error.fieldErrors.file").exists());
    }

    @Test
    void deleteReviewReturnsNoContent() throws Exception {
        doNothing().when(reviewService).delete(USER_ID, 900L);

        mockMvc.perform(delete("/api/reviews/900"))
                .andExpect(status().isNoContent());

        verify(reviewService).delete(USER_ID, 900L);
    }

    @Test
    void deleteReviewMapsForbiddenAndNotFound() throws Exception {
        doThrow(BusinessException.forbidden("无权删除该评价")).when(reviewService).delete(USER_ID, 901L);
        mockMvc.perform(delete("/api/reviews/901"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("FORBIDDEN"));

        doThrow(BusinessException.notFound("评价不存在")).when(reviewService).delete(USER_ID, 999L);
        mockMvc.perform(delete("/api/reviews/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }
}
