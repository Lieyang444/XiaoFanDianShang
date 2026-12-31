package com.xiaofandianshang.mall.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.parameters.HeaderParameter;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springdoc.core.customizers.OperationCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * OpenAPI 文档配置：元信息、Bearer 鉴权方案、统一错误模型，
 * 以及按路径/方法自动注入鉴权与 Idempotency-Key 要求的 OperationCustomizer。
 */
@Configuration
public class OpenApiConfig {

    static final String SECURITY_SCHEME_NAME = "bearerAuth";
    static final String IDEMPOTENCY_HEADER_NAME = "Idempotency-Key";

    private static final String API_DESCRIPTION = String.join("\n",
            "小樊电商平台双端 API（微信小程序/买家 Web 端 + Web 运营后台）。",
            "",
            "- **金额**：所有金额字段以整数分传输（如 `priceCents`、`totalAmountCents`），禁止小数与浮点计算。",
            "- **时间**：服务端按 UTC+8 记录，响应为带 `+08:00` 的 ISO 8601 字符串，不接受客户端时间字段。",
            "- **错误契约**：非 2xx 统一返回 `{ \"error\": { \"code\", \"message\", \"fieldErrors\"? } }`，"
                    + "错误码如 `INVALID_REQUEST`、`UNAUTHENTICATED`、`FORBIDDEN`、`NOT_FOUND`、`INVALID_STATE_TRANSITION` 等。",
            "- **鉴权**：需要登录的接口使用 `Authorization: Bearer <token>`；`/api/admin/**` 需要 `ADMIN` 角色。",
            "- **评价**：仅本人 `COMPLETED` 订单可提交一条评价（评分 1-5，文字 0-500，图片 0-6 张站内地址），"
                    + "重复提交返回 `409 REVIEW_EXISTS`；仅评价作者本人可调用 `DELETE /api/reviews/{id}` 删除，"
                    + "他人与运营账号返回 `403 FORBIDDEN`；不提供商家修改或删除评价接口。",
            "- **幂等**：除 `POST /api/auth/login`、`POST /api/auth/wechat-login`、`POST /api/auth/sms-code`、"
                    + "`POST /api/auth/phone-login`、微信支付回调 `POST /api/payments/wechat/notify` 与微信退款回调 "
                    + "`POST /api/refunds/wechat/notify` 外，所有写接口"
                    + "（POST/PUT/PATCH/DELETE）必须携带 `Idempotency-Key` 请求头，格式 `^[A-Za-z0-9._:-]{8,128}$`。");

    private static final Set<RequestMethod> WRITE_METHODS =
            Set.of(RequestMethod.POST, RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);

    private static final Set<String> IDEMPOTENCY_EXCLUDED_PATHS =
            Set.of("/api/auth/login", "/api/auth/wechat-login", "/api/auth/sms-code", "/api/auth/phone-login",
                    "/api/payments/wechat/notify", "/api/refunds/wechat/notify");

    private static final Set<String> PUBLIC_POST_PATHS =
            Set.of("/api/payments/wechat/notify", "/api/refunds/wechat/notify");

    private static final List<String> BEARER_PROTECTED_PREFIXES = List.of(
            "/api/admin", "/api/users", "/api/addresses", "/api/orders", "/api/refunds", "/api/reviews",
            "/api/posts", "/api/funnel-events");

    private static final List<String> PUBLIC_GET_PREFIXES = List.of(
            "/api/products", "/api/categories", "/api/files/avatars", "/api/files/products", "/api/files/reviews", "/api/posts");

    @Bean
    public OpenAPI mallOpenAPI() {
        return new OpenAPI()
                .info(new Info()
                        .title("小樊电商平台 API")
                        .version("0.1.0")
                        .description(API_DESCRIPTION))
                .components(new Components()
                        .addSecuritySchemes(SECURITY_SCHEME_NAME, new SecurityScheme()
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("运营登录或买家微信登录返回的 JWT，使用 Authorization: Bearer <token> 传递"))
                        .addSchemas("ApiError", apiErrorSchema()));
    }

    @Bean
    public OpenApiCustomizer mallOpenApiCustomizer() {
        return openAPI -> {
            if (openAPI.getComponents() == null) {
                openAPI.setComponents(new Components());
            }
            openAPI.getComponents().addSchemas("ApiError", apiErrorSchema());
        };
    }

    @Bean
    public OperationCustomizer mallOperationCustomizer() {
        return (operation, handlerMethod) -> {
            String path = resolvePath(handlerMethod);
            RequestMethod method = resolveMethod(handlerMethod);
            if (path == null) {
                return operation;
            }
            boolean publicPost = method == RequestMethod.POST && PUBLIC_POST_PATHS.contains(path);
            if (requiresBearer(path) && !publicPost && !(method == RequestMethod.GET && isPublicGet(path))) {
                ensureBearerSecurity(operation);
            }
            if (method != null && WRITE_METHODS.contains(method)
                    && path.startsWith("/api/") && !IDEMPOTENCY_EXCLUDED_PATHS.contains(path)) {
                ensureIdempotencyHeader(operation);
            }
            return operation;
        };
    }

    private Schema<?> apiErrorSchema() {
        ObjectSchema fieldErrors = new ObjectSchema();
        fieldErrors.setDescription("字段级校验错误，键为字段名、值为中文错误说明");
        fieldErrors.setAdditionalProperties(new StringSchema());

        ObjectSchema errorDetail = new ObjectSchema();
        errorDetail.setDescription("错误详情");
        errorDetail.addProperty("code", new StringSchema()
                .description("错误码，如 INVALID_REQUEST、UNAUTHENTICATED、FORBIDDEN、NOT_FOUND")
                .example("INVALID_REQUEST"));
        errorDetail.addProperty("message", new StringSchema()
                .description("人类可读的错误说明")
                .example("请求参数校验失败"));
        errorDetail.addProperty("fieldErrors", fieldErrors);

        ObjectSchema apiError = new ObjectSchema();
        apiError.setDescription("统一错误响应");
        apiError.addProperty("error", errorDetail);
        return apiError;
    }

    private void ensureBearerSecurity(io.swagger.v3.oas.models.Operation operation) {
        List<SecurityRequirement> security = operation.getSecurity();
        if (security == null) {
            security = new ArrayList<>();
            operation.setSecurity(security);
        }
        boolean present = security.stream()
                .anyMatch(requirement -> requirement.keySet().contains(SECURITY_SCHEME_NAME));
        if (!present) {
            security.add(new SecurityRequirement().addList(SECURITY_SCHEME_NAME));
        }
    }

    private void ensureIdempotencyHeader(io.swagger.v3.oas.models.Operation operation) {
        List<Parameter> parameters = operation.getParameters();
        if (parameters == null) {
            parameters = new ArrayList<>();
            operation.setParameters(parameters);
        }
        boolean present = parameters.stream()
                .anyMatch(parameter -> IDEMPOTENCY_HEADER_NAME.equals(parameter.getName())
                        && "header".equalsIgnoreCase(parameter.getIn()));
        if (present) {
            return;
        }
        HeaderParameter header = new HeaderParameter();
        header.setName(IDEMPOTENCY_HEADER_NAME);
        header.setIn("header");
        header.setRequired(true);
        header.setDescription("写接口幂等键（8-128 位字母、数字或 . _ : -）；"
                + "同键同请求重放首次成功响应，不同请求体返回 409 IDEMPOTENCY_KEY_REUSED");
        header.setSchema(new StringSchema()
                .pattern("^[A-Za-z0-9._:-]{8,128}$")
                .example("order-20261231-0001"));
        parameters.add(header);
    }

    private boolean requiresBearer(String path) {
        return BEARER_PROTECTED_PREFIXES.stream()
                .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    private boolean isPublicGet(String path) {
        return PUBLIC_GET_PREFIXES.stream()
                .anyMatch(prefix -> path.equals(prefix) || path.startsWith(prefix + "/"));
    }

    private String resolvePath(HandlerMethod handlerMethod) {
        RequestMapping methodMapping =
                AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), RequestMapping.class);
        if (methodMapping == null) {
            return null;
        }
        RequestMapping typeMapping =
                AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getBeanType(), RequestMapping.class);
        String base = normalizePath(firstPath(typeMapping));
        String sub = firstPath(methodMapping);
        if (sub.isEmpty()) {
            return base.isEmpty() ? "/" : base;
        }
        String normalizedSub = sub.startsWith("/") ? sub : "/" + sub;
        if (base.isEmpty() || "/".equals(base)) {
            return normalizedSub;
        }
        return base + normalizedSub;
    }

    private RequestMethod resolveMethod(HandlerMethod handlerMethod) {
        RequestMapping methodMapping =
                AnnotatedElementUtils.findMergedAnnotation(handlerMethod.getMethod(), RequestMapping.class);
        if (methodMapping == null || methodMapping.method().length == 0) {
            return null;
        }
        return methodMapping.method()[0];
    }

    private String firstPath(RequestMapping mapping) {
        if (mapping == null) {
            return "";
        }
        if (mapping.path().length > 0) {
            return mapping.path()[0];
        }
        if (mapping.value().length > 0) {
            return mapping.value()[0];
        }
        return "";
    }

    private String normalizePath(String path) {
        if (path == null || path.isBlank()) {
            return "";
        }
        String normalized = path.startsWith("/") ? path : "/" + path;
        if (normalized.length() > 1 && normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }
}
