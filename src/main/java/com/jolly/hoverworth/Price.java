package com.jolly.hoverworth;

/**
 * A price for one item. SELL is what the shop pays for it, BUY is what it costs in the shop
 * (used when an item cannot be sold).
 */
public record Price(double amount, Kind kind) {
    public enum Kind {SELL, BUY}
}
