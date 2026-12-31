package com.xiaofandianshang.mall.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PhoneUtilsTest {

    @Test
    void masksElevenDigitPhoneKeepingFirstThreeAndLastFour() {
        assertEquals("138****0000", PhoneUtils.maskPhone("13800000000"));
        assertEquals("139****5678", PhoneUtils.maskPhone(" 13912345678 "));
    }

    @Test
    void maskReturnsNullForUnboundAndMasksOtherShapesCompletely() {
        assertNull(PhoneUtils.maskPhone(null));
        assertNull(PhoneUtils.maskPhone(""));
        assertNull(PhoneUtils.maskPhone("   "));
        assertEquals("****", PhoneUtils.maskPhone("12345"));
    }

    @Test
    void validatesMainlandMobilePattern() {
        assertTrue(PhoneUtils.isValid("13800000000"));
        assertTrue(PhoneUtils.isValid(" 19912345678 "));
        assertFalse(PhoneUtils.isValid(null));
        assertFalse(PhoneUtils.isValid(""));
        assertFalse(PhoneUtils.isValid("12800000000"));
        assertFalse(PhoneUtils.isValid("1380000000"));
        assertFalse(PhoneUtils.isValid("138000000001"));
        assertFalse(PhoneUtils.isValid("138 0000 0000"));
        assertFalse(PhoneUtils.isValid("1380000000a"));
    }

    @Test
    void normalizeTrimsValidPhoneAndRejectsInvalid() {
        assertEquals("13912345678", PhoneUtils.normalize(" 13912345678 "));
        assertNull(PhoneUtils.normalize("12345"));
        assertNull(PhoneUtils.normalize(null));
    }
}
