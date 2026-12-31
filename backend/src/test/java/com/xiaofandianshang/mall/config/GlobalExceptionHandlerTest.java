package com.xiaofandianshang.mall.config;

import com.xiaofandianshang.mall.dto.ErrorResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void maxUploadSizeMapsToPayloadTooLarge() {
        ResponseEntity<ErrorResponse> response =
                handler.handleMaxUploadSize(new MaxUploadSizeExceededException(2 * 1024 * 1024));
        assertEquals(HttpStatus.PAYLOAD_TOO_LARGE, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("PAYLOAD_TOO_LARGE", response.getBody().error().code());
        assertEquals("no-store", response.getHeaders().getCacheControl());
    }

    @Test
    void missingMultipartPartMapsToInvalidRequest() {
        ResponseEntity<ErrorResponse> response =
                handler.handleMultipart(new MissingServletRequestPartException("file"));
        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        assertEquals("INVALID_REQUEST", response.getBody().error().code());
    }
}
