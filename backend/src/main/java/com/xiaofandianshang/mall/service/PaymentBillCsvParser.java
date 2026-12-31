package com.xiaofandianshang.mall.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 微信交易账单 CSV 解析：按表头列名解析，不依赖固定列序号；金额「元」以 BigDecimal 精确转整数分。
 * 仅保留 交易状态=SUCCESS 且 微信订单号 非空 的支付交易行。
 */
final class PaymentBillCsvParser {

    private static final String COL_TIME = "交易时间";
    private static final String COL_TRANSACTION_ID = "微信订单号";
    private static final String COL_ORDER_NO = "商户订单号";
    private static final String COL_STATUS = "交易状态";
    private static final String COL_AMOUNT = "订单金额";

    private PaymentBillCsvParser() {
    }

    static List<PayBillGateway.TradeBillRow> parse(String content) {
        if (content == null || content.isBlank()) {
            return List.of();
        }
        String normalized = content.startsWith("\uFEFF") ? content.substring(1) : content;
        List<List<String>> rows = parseCsv(normalized);
        int headerIndex = -1;
        Map<String, Integer> columnIndex = new HashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row == null || row.size() < 4) {
                continue;
            }
            Map<String, Integer> candidate = indexHeader(row);
            if (candidate.containsKey(COL_TRANSACTION_ID) && candidate.containsKey(COL_STATUS)
                    && candidate.containsKey(COL_AMOUNT) && candidate.containsKey(COL_ORDER_NO)) {
                headerIndex = i;
                columnIndex = candidate;
                break;
            }
        }
        if (headerIndex < 0) {
            throw new IllegalStateException("账单文件缺少表头");
        }
        List<PayBillGateway.TradeBillRow> result = new ArrayList<>();
        for (int i = headerIndex + 1; i < rows.size(); i++) {
            List<String> row = rows.get(i);
            if (row == null || row.isEmpty()) {
                continue;
            }
            if (isBlankRow(row)) {
                continue;
            }
            String transactionId = cell(row, columnIndex.get(COL_TRANSACTION_ID));
            String status = cell(row, columnIndex.get(COL_STATUS));
            if (!"SUCCESS".equals(status) || transactionId.isBlank()) {
                continue;
            }
            String orderNo = cell(row, columnIndex.get(COL_ORDER_NO));
            String amountRaw = cell(row, columnIndex.get(COL_AMOUNT));
            long amountCents = toCents(amountRaw);
            result.add(new PayBillGateway.TradeBillRow(transactionId, orderNo, amountCents));
        }
        return result;
    }

    private static Map<String, Integer> indexHeader(List<String> headerRow) {
        Map<String, Integer> index = new HashMap<>();
        for (int i = 0; i < headerRow.size(); i++) {
            String name = headerRow.get(i) == null ? "" : headerRow.get(i).trim();
            if (!name.isEmpty()) {
                index.putIfAbsent(name, i);
            }
        }
        return index;
    }

    private static boolean isBlankRow(List<String> row) {
        for (String value : row) {
            if (value != null && !value.isBlank()) {
                return false;
            }
        }
        return true;
    }

    private static String cell(List<String> row, Integer index) {
        if (index == null || index < 0 || index >= row.size() || row.get(index) == null) {
            return "";
        }
        return row.get(index).trim();
    }

    static long toCents(String rawYuan) {
        if (rawYuan == null || rawYuan.isBlank()) {
            throw new IllegalStateException("账单金额为空");
        }
        try {
            BigDecimal yuan = new BigDecimal(rawYuan.trim());
            return yuan.movePointRight(2).longValueExact();
        } catch (NumberFormatException | ArithmeticException ex) {
            throw new IllegalStateException("账单金额格式非法");
        }
    }

    private static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> current = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        field.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == ',') {
                current.add(field.toString());
                field.setLength(0);
            } else if (c == '\n') {
                current.add(field.toString());
                field.setLength(0);
                rows.add(new ArrayList<>(current));
                current.clear();
            } else if (c != '\r') {
                field.append(c);
            }
        }
        if (field.length() > 0 || !current.isEmpty()) {
            current.add(field.toString());
            rows.add(new ArrayList<>(current));
        }
        return rows;
    }
}
