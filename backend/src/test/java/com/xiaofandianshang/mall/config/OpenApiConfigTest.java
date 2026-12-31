package com.xiaofandianshang.mall.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.method.HandlerMethod;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class OpenApiConfigTest {

    private final OpenApiConfig config = new OpenApiConfig();

    static class DummyController {
        @PostMapping("/api/admin/products")
        public void createProduct() {
        }

        @PutMapping("/api/admin/products/{id}")
        public void updateProduct() {
        }

        @DeleteMapping("/api/admin/products/{id}")
        public void deleteProduct() {
        }

        @PostMapping("/api/auth/login")
        public void login() {
        }

        @PostMapping("/api/auth/wechat-login")
        public void wechatLogin() {
        }

        @PostMapping("/api/auth/sms-code")
        public void sendSmsCode() {
        }

        @PostMapping("/api/auth/phone-login")
        public void phoneLogin() {
        }

        @GetMapping("/api/products")
        public void listProducts() {
        }

        @PostMapping("/api/orders")
        public void createOrder() {
        }

        @GetMapping("/api/products/{productId}/reviews")
        public void listProductReviews() {
        }

        @GetMapping("/api/reviews/mine")
        public void listMyReviews() {
        }

        @PostMapping("/api/orders/{orderNo}/reviews")
        public void createReview() {
        }

        @PostMapping("/api/reviews/images")
        public void uploadReviewImage() {
        }

        @DeleteMapping("/api/reviews/{id}")
        public void deleteReview() {
        }

        @GetMapping("/api/files/reviews/{name}")
        public void getReviewImage() {
        }

        @PostMapping("/api/payments/wechat/notify")
        public void wechatNotify() {
        }

        @GetMapping("/api/posts")
        public void listPosts() {
        }

        @GetMapping("/api/posts/{id}")
        public void getPost() {
        }

        @PostMapping("/api/posts")
        public void createPost() {
        }

        @PutMapping("/api/posts/{id}")
        public void updatePost() {
        }

        @DeleteMapping("/api/posts/{id}")
        public void deletePost() {
        }

        @PostMapping("/api/refunds/wechat/notify")
        public void refundNotify() {
        }

        @PostMapping("/api/funnel-events")
        public void reportFunnelEvent() {
        }
    }

    private HandlerMethod handler(String methodName) throws NoSuchMethodException {
        DummyController bean = new DummyController();
        Method method = DummyController.class.getMethod(methodName);
        return new HandlerMethod(bean, method);
    }

    private Operation customize(String methodName) throws NoSuchMethodException {
        Operation operation = new Operation();
        return config.mallOperationCustomizer().customize(operation, handler(methodName));
    }

    private Parameter headerParam(Operation operation, String name) {
        return operation.getParameters() == null ? null : operation.getParameters().stream()
                .filter(p -> name.equals(p.getName()))
                .findFirst()
                .orElse(null);
    }

    private boolean requiresBearer(Operation operation) {
        if (operation.getSecurity() == null) {
            return false;
        }
        return operation.getSecurity().stream()
                .map(SecurityRequirement::keySet)
                .anyMatch(keys -> keys.contains("bearerAuth"));
    }

    @Test
    void writeAdminOperationsRequireIdempotencyKeyAndBearerAuth() throws Exception {
        for (String methodName : List.of("createProduct", "updateProduct", "deleteProduct")) {
            Operation operation = customize(methodName);

            Parameter idempotency = headerParam(operation, "Idempotency-Key");
            assertThat(idempotency).as(methodName + " should document Idempotency-Key").isNotNull();
            assertThat(idempotency.getIn()).isEqualTo("header");
            assertThat(idempotency.getRequired()).isTrue();
            assertThat(idempotency.getDescription()).contains("8-128");
            assertThat(requiresBearer(operation)).as(methodName + " should require bearerAuth").isTrue();
        }
    }

    @Test
    void loginOperationsDoNotRequireIdempotencyKeyOrBearerAuth() throws Exception {
        for (String methodName : List.of("login", "wechatLogin")) {
            Operation operation = customize(methodName);

            assertThat(headerParam(operation, "Idempotency-Key")).isNull();
            assertThat(requiresBearer(operation)).isFalse();
        }
    }

    @Test
    void publicReadOperationsDoNotRequireBearerAuthAndWritesGetIdempotencyKey() throws Exception {
        Operation listProducts = customize("listProducts");
        assertThat(requiresBearer(listProducts)).isFalse();
        assertThat(headerParam(listProducts, "Idempotency-Key")).isNull();

        Operation productReviews = customize("listProductReviews");
        assertThat(requiresBearer(productReviews)).isFalse();
        assertThat(headerParam(productReviews, "Idempotency-Key")).isNull();

        Operation createOrder = customize("createOrder");
        assertThat(requiresBearer(createOrder)).isTrue();
        Parameter idempotency = headerParam(createOrder, "Idempotency-Key");
        assertThat(idempotency).isNotNull();
        assertThat(idempotency.getIn()).isEqualTo("header");
        assertThat(idempotency.getRequired()).isTrue();
    }

    @Test
    void postReadsArePublicAndPostWritesRequireBearerAndIdempotencyKey() throws Exception {
        for (String methodName : List.of("listPosts", "getPost")) {
            Operation operation = customize(methodName);

            assertThat(requiresBearer(operation)).as(methodName + " should be public").isFalse();
            assertThat(headerParam(operation, "Idempotency-Key")).as(methodName + " should not need idempotency").isNull();
        }
        for (String methodName : List.of("createPost", "updatePost", "deletePost")) {
            Operation operation = customize(methodName);

            assertThat(requiresBearer(operation)).as(methodName + " should require bearerAuth").isTrue();
            Parameter idempotency = headerParam(operation, "Idempotency-Key");
            assertThat(idempotency).as(methodName + " should document Idempotency-Key").isNotNull();
            assertThat(idempotency.getIn()).isEqualTo("header");
            assertThat(idempotency.getRequired()).isTrue();
        }
    }

    @Test
    void wechatPayNotifyDoesNotRequireIdempotencyKeyOrBearerAuth() throws Exception {
        Operation operation = customize("wechatNotify");

        assertThat(headerParam(operation, "Idempotency-Key")).isNull();
        assertThat(requiresBearer(operation)).isFalse();
    }

    @Test
    void refundNotifyDoesNotRequireIdempotencyKeyOrBearerAuthAndFunnelEventsRequireBoth() throws Exception {
        Operation refundNotify = customize("refundNotify");
        assertThat(headerParam(refundNotify, "Idempotency-Key")).isNull();
        assertThat(requiresBearer(refundNotify)).isFalse();

        Operation funnel = customize("reportFunnelEvent");
        assertThat(requiresBearer(funnel)).isTrue();
        Parameter idempotency = headerParam(funnel, "Idempotency-Key");
        assertThat(idempotency).isNotNull();
        assertThat(idempotency.getIn()).isEqualTo("header");
        assertThat(idempotency.getRequired()).isTrue();
    }

    @Test
    void smsEndpointsDoNotRequireBearerOrIdempotencyKey() throws Exception {
        for (String methodName : List.of("sendSmsCode", "phoneLogin")) {
            Operation operation = customize(methodName);
            assertThat(requiresBearer(operation)).isFalse();
            assertThat(headerParam(operation, "Idempotency-Key")).isNull();
        }
    }

    @Test
    void reviewEndpointsDocumentAuthAndIdempotencyRequirements() throws Exception {
        Operation listMine = customize("listMyReviews");
        assertThat(requiresBearer(listMine)).isTrue();
        assertThat(headerParam(listMine, "Idempotency-Key")).isNull();

        Operation getReviewImage = customize("getReviewImage");
        assertThat(requiresBearer(getReviewImage)).isFalse();
        assertThat(headerParam(getReviewImage, "Idempotency-Key")).isNull();

        for (String methodName : List.of("createReview", "uploadReviewImage", "deleteReview")) {
            Operation operation = customize(methodName);
            assertThat(requiresBearer(operation)).as(methodName + " should require bearerAuth").isTrue();
            Parameter idempotency = headerParam(operation, "Idempotency-Key");
            assertThat(idempotency).as(methodName + " should document Idempotency-Key").isNotNull();
            assertThat(idempotency.getIn()).isEqualTo("header");
            assertThat(idempotency.getRequired()).isTrue();
        }
    }

    @Test
    void customizerIsIdempotentWhenAppliedTwice() throws Exception {        HandlerMethod handlerMethod = handler("createProduct");
        Operation operation = new Operation();
        config.mallOperationCustomizer().customize(operation, handlerMethod);
        config.mallOperationCustomizer().customize(operation, handlerMethod);

        long headerCount = operation.getParameters().stream()
                .filter(p -> "Idempotency-Key".equals(p.getName()))
                .count();
        long securityCount = operation.getSecurity().stream()
                .filter(req -> req.keySet().contains("bearerAuth"))
                .count();
        assertThat(headerCount).isEqualTo(1);
        assertThat(securityCount).isEqualTo(1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void openApiBeanDefinesInfoSecuritySchemeAndErrorModel() {
        OpenAPI openAPI = config.mallOpenAPI();

        assertThat(openAPI.getInfo().getTitle()).isEqualTo("小樊电商平台 API");
        assertThat(openAPI.getInfo().getVersion()).isNotBlank();
        assertThat(openAPI.getInfo().getDescription())
                .contains("整数分")
                .contains("UTC+8")
                .contains("Idempotency-Key")
                .contains("Bearer")
                .contains("error");

        assertThat(openAPI.getComponents().getSecuritySchemes()).containsKey("bearerAuth");
        var scheme = openAPI.getComponents().getSecuritySchemes().get("bearerAuth");
        assertThat(scheme.getType()).isEqualTo(io.swagger.v3.oas.models.security.SecurityScheme.Type.HTTP);
        assertThat(scheme.getScheme()).isEqualTo("bearer");
        assertThat(scheme.getBearerFormat()).isEqualTo("JWT");

        Schema<?> apiError = openAPI.getComponents().getSchemas().get("ApiError");
        assertThat(apiError).isNotNull();
        Map<String, Schema> properties = (Map<String, Schema>) apiError.getProperties();
        Schema<?> error = properties.get("error");
        assertThat(error).isNotNull();
        Map<String, Schema> errorProperties = (Map<String, Schema>) error.getProperties();
        assertThat(errorProperties).containsKeys("code", "message", "fieldErrors");
    }

    @SuppressWarnings("unchecked")
    @Test
    void openApiCustomizerAddsApiErrorSchemaToGeneratedDocument() {
        OpenAPI openAPI = new OpenAPI();
        config.mallOpenApiCustomizer().customise(openAPI);

        Schema<?> apiError = openAPI.getComponents().getSchemas().get("ApiError");
        assertThat(apiError).isNotNull();
        Map<String, Schema> properties = (Map<String, Schema>) apiError.getProperties();
        Schema<?> error = properties.get("error");
        assertThat(error).isNotNull();
        assertThat((Map<String, Schema>) error.getProperties()).containsKeys("code", "message", "fieldErrors");
    }
}
