package com.xiaofandianshang.mall.service;

import com.xiaofandianshang.mall.config.WxPayProperties;
import com.xiaofandianshang.mall.dto.PageResponse;
import com.xiaofandianshang.mall.dto.ReconDiffResponse;
import com.xiaofandianshang.mall.dto.ReconRunResponse;
import com.xiaofandianshang.mall.entity.Payment;
import com.xiaofandianshang.mall.entity.ReconDiff;
import com.xiaofandianshang.mall.repository.PaymentMapper;
import com.xiaofandianshang.mall.repository.ReconDiffMapper;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 每日支付对账：只读 payment/payment 相关表，只写 recon_diff；严禁修改资金数据。
 */
@Service
@RequiredArgsConstructor
public class PaymentReconService {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconService.class);
    public static final String DIFF_LOCAL_ONLY = "LOCAL_ONLY";
    public static final String DIFF_WX_ONLY = "WX_ONLY";
    public static final String DIFF_AMOUNT_MISMATCH = "AMOUNT_MISMATCH";
    public static final String STATUS_OPEN = "OPEN";
    public static final String STATUS_RESOLVED = "RESOLVED";
    private static final Set<String> DIFF_TYPES = Set.of(DIFF_LOCAL_ONLY, DIFF_WX_ONLY, DIFF_AMOUNT_MISMATCH);
    private static final Set<String> STATUSES = Set.of(STATUS_OPEN, STATUS_RESOLVED);
    private static final int MAX_PAGE_SIZE = 50;

    private final PaymentMapper paymentMapper;
    private final ReconDiffMapper reconDiffMapper;
    private final WxPayProperties payProperties;
    private final MockPayBillGateway mockPayBillGateway;
    private final WechatPayBillGateway wechatPayBillGateway;
    private final AlertService alertService;
    private final Clock clock;

    public ReconRunResponse runForDate(LocalDate bizDate) {
        long start = System.currentTimeMillis();
        LocalDate targetDate = bizDate == null ? LocalDate.now(clock).minusDays(1) : bizDate;
        PayBillGateway gateway = payProperties.isMock() ? mockPayBillGateway : wechatPayBillGateway;
        List<PayBillGateway.TradeBillRow> wxRows;
        try {
            wxRows = gateway.fetchTradeBill(targetDate);
        } catch (Exception ex) {
            String code = ex instanceof BusinessException be ? be.getCode() : "RECON_BILL_FETCH_FAILED";
            alertService.reconFailed(targetDate.toString(), code, "微信账单获取失败");
            if (ex instanceof BusinessException be) {
                throw be;
            }
            throw BusinessException.of(HttpStatus.BAD_GATEWAY, "RECON_BILL_FETCH_FAILED", "微信账单获取失败");
        }
        List<Payment> localPayments = paymentMapper.findByPaidAtRange(
                targetDate.atStartOfDay(), targetDate.plusDays(1).atStartOfDay());
        Map<String, Payment> localByTx = new LinkedHashMap<>();
        if (localPayments != null) {
            for (Payment payment : localPayments) {
                if (payment.getTransactionId() == null || payment.getTransactionId().isBlank()) {
                    continue;
                }
                localByTx.putIfAbsent(payment.getTransactionId(), payment);
            }
        }
        Map<String, PayBillGateway.TradeBillRow> wxByTx = new LinkedHashMap<>();
        if (wxRows != null) {
            for (PayBillGateway.TradeBillRow row : wxRows) {
                if (row == null || row.transactionId() == null || row.transactionId().isBlank()) {
                    log.warn("RECON_BILL_ROW_MISSING_TRANSACTION_ID bizDate={}", targetDate);
                    continue;
                }
                wxByTx.putIfAbsent(row.transactionId(), row);
            }
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int matchedCount = 0;
        int localOnlyCount = 0;
        int wxOnlyCount = 0;
        int amountMismatchCount = 0;
        int newDiffCount = 0;
        for (Map.Entry<String, Payment> entry : localByTx.entrySet()) {
            String transactionId = entry.getKey();
            Payment payment = entry.getValue();
            long localAmount = payment.getAmountCents() == null ? 0L : payment.getAmountCents();
            PayBillGateway.TradeBillRow wx = wxByTx.get(transactionId);
            if (wx == null) {
                localOnlyCount++;
                if (insertDiffIfAbsent(targetDate, transactionId, payment.getOrderNo(), DIFF_LOCAL_ONLY,
                        localAmount, null, now)) {
                    newDiffCount++;
                    alertService.reconDiff(targetDate.toString(), transactionId, payment.getOrderNo(),
                            DIFF_LOCAL_ONLY, localAmount, null);
                }
            } else if (localAmount != wx.amountCents()) {
                amountMismatchCount++;
                if (insertDiffIfAbsent(targetDate, transactionId, payment.getOrderNo(), DIFF_AMOUNT_MISMATCH,
                        localAmount, wx.amountCents(), now)) {
                    newDiffCount++;
                    alertService.reconDiff(targetDate.toString(), transactionId, payment.getOrderNo(),
                            DIFF_AMOUNT_MISMATCH, localAmount, wx.amountCents());
                }
            } else {
                matchedCount++;
            }
        }
        for (Map.Entry<String, PayBillGateway.TradeBillRow> entry : wxByTx.entrySet()) {
            String transactionId = entry.getKey();
            if (localByTx.containsKey(transactionId)) {
                continue;
            }
            PayBillGateway.TradeBillRow row = entry.getValue();
            wxOnlyCount++;
            if (insertDiffIfAbsent(targetDate, transactionId, row.orderNo(), DIFF_WX_ONLY,
                    null, row.amountCents(), now)) {
                newDiffCount++;
                alertService.reconDiff(targetDate.toString(), transactionId, row.orderNo(),
                        DIFF_WX_ONLY, null, row.amountCents());
            }
        }
        int diffCount = localOnlyCount + wxOnlyCount + amountMismatchCount;
        long durationMs = System.currentTimeMillis() - start;
        log.info("RECON_RESULT bizDate={} localCount={} wechatCount={} matchedCount={} diffCount={} "
                        + "localOnlyCount={} wxOnlyCount={} amountMismatchCount={} newDiffCount={} durationMs={}",
                targetDate, localByTx.size(), wxByTx.size(), matchedCount, diffCount,
                localOnlyCount, wxOnlyCount, amountMismatchCount, newDiffCount, durationMs);
        return new ReconRunResponse(targetDate, localByTx.size(), wxByTx.size(), matchedCount,
                diffCount, localOnlyCount, wxOnlyCount, amountMismatchCount, durationMs, "SUCCESS");
    }

    public ReconRunResponse runManual(String bizDateRaw) {
        LocalDate yesterday = LocalDate.now(clock).minusDays(1);
        LocalDate bizDate = yesterday;
        if (bizDateRaw != null && !bizDateRaw.isBlank()) {
            try {
                bizDate = LocalDate.parse(bizDateRaw.trim());
            } catch (DateTimeParseException ex) {
                Map<String, String> errors = new LinkedHashMap<>();
                errors.put("bizDate", "bizDate 格式需为 yyyy-MM-dd");
                throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "请求参数校验失败", errors);
            }
            if (bizDate.isAfter(yesterday)) {
                Map<String, String> errors = new LinkedHashMap<>();
                errors.put("bizDate", "bizDate 不能晚于昨日");
                throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST",
                        "请求参数校验失败", errors);
            }
        }
        return runForDate(bizDate);
    }

    public PageResponse<ReconDiffResponse> listDiffs(String bizDateRaw, String statusRaw, String diffTypeRaw,
                                                     Integer page, Integer size) {
        Map<String, String> errors = new LinkedHashMap<>();
        LocalDate bizDate = null;
        if (bizDateRaw != null && !bizDateRaw.isBlank()) {
            try {
                bizDate = LocalDate.parse(bizDateRaw.trim());
            } catch (DateTimeParseException ex) {
                errors.put("bizDate", "bizDate 格式需为 yyyy-MM-dd");
            }
        }
        String status = null;
        if (statusRaw != null && !statusRaw.isBlank()) {
            status = statusRaw.trim().toUpperCase();
            if (!STATUSES.contains(status)) {
                errors.put("status", "对账差异状态参数不正确");
            }
        }
        String diffType = null;
        if (diffTypeRaw != null && !diffTypeRaw.isBlank()) {
            diffType = diffTypeRaw.trim().toUpperCase();
            if (!DIFF_TYPES.contains(diffType)) {
                errors.put("diffType", "差异类型参数不正确");
            }
        }
        Paging.Params params = Paging.parse(page, size, 20, MAX_PAGE_SIZE, errors);
        if (!errors.isEmpty() || params == null) {
            throw BusinessException.withFields(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "请求参数校验失败", errors);
        }
        long total = reconDiffMapper.countAdmin(bizDate, status, diffType);
        List<ReconDiffResponse> items = total == 0
                ? List.of()
                : reconDiffMapper.findAdmin(bizDate, status, diffType, params.offset(), params.size())
                        .stream().map(this::toResponse).toList();
        return new PageResponse<>(items, total, params.page(), params.size());
    }

    public ReconDiffResponse resolve(Long id) {
        ReconDiff diff = reconDiffMapper.findById(id);
        if (diff == null) {
            throw BusinessException.notFound("对账差异不存在");
        }
        if (STATUS_RESOLVED.equals(diff.getStatus())) {
            return toResponse(diff);
        }
        LocalDateTime now = LocalDateTime.now(clock);
        int updated = reconDiffMapper.markResolved(id, now);
        if (updated == 0) {
            ReconDiff latest = reconDiffMapper.findById(id);
            if (latest == null) {
                throw BusinessException.notFound("对账差异不存在");
            }
            return toResponse(latest);
        }
        return toResponse(reconDiffMapper.findById(id));
    }

    private boolean insertDiffIfAbsent(LocalDate bizDate, String transactionId, String orderNo, String diffType,
                                       Long localAmountCents, Long wxAmountCents, LocalDateTime now) {
        if (reconDiffMapper.findByUnique(bizDate, transactionId, diffType) != null) {
            return false;
        }
        try {
            reconDiffMapper.insert(ReconDiff.builder()
                    .bizDate(bizDate)
                    .transactionId(transactionId)
                    .orderNo(orderNo)
                    .diffType(diffType)
                    .localAmountCents(localAmountCents)
                    .wxAmountCents(wxAmountCents)
                    .status(STATUS_OPEN)
                    .createdAt(now)
                    .updatedAt(now)
                    .build());
            return true;
        } catch (DuplicateKeyException ex) {
            return false;
        }
    }

    private ReconDiffResponse toResponse(ReconDiff diff) {
        return new ReconDiffResponse(
                diff.getId(),
                diff.getBizDate(),
                diff.getTransactionId(),
                diff.getOrderNo(),
                diff.getDiffType(),
                diff.getLocalAmountCents(),
                diff.getWxAmountCents(),
                diff.getStatus(),
                diff.getCreatedAt(),
                diff.getUpdatedAt());
    }
}
