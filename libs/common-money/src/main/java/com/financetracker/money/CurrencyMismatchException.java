package com.financetracker.money;

/**
 * Thrown when two amounts in different currencies are combined or compared.
 * Adding 100 VND to 100 USD is a bug, never a conversion: conversion needs an explicit
 * exchange rate.
 */
public class CurrencyMismatchException extends IllegalArgumentException {

    public CurrencyMismatchException(CurrencyCode expected, CurrencyCode actual) {
        super("Currency mismatch: expected " + expected + " but was " + actual);
    }
}
