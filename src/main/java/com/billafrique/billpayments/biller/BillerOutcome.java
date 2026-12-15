package com.billafrique.billpayments.biller;

/**
 * Every possible biller response, collapsed into what it means for OUR money.
 */
public enum BillerOutcome {
    /** 200 + SUCCESS: the bill was paid. Final. */
    SUCCESS,
    /** 200 + FAILED: the biller definitely did NOT fulfil it. Safe to refund. */
    FAILED,
    /** 200 + PENDING: the biller accepted it and is still working on it. Check later. */
    PENDING,
    /** 400: the biller rejected the request as invalid, so nothing was processed. Safe to refund. */
    REJECTED,
    /** 409: a payment with this requestRef already exists at the biller. Ask for its status. */
    DUPLICATE,
    /** 404 on status check: the biller has no record, so it never processed it. Safe to re-submit. */
    NOT_FOUND,
    /** 5xx, timeout, connection error or unreadable body: it MAY or may NOT have been processed. Never refund on this. */
    UNKNOWN
}
