package com.flowkoin.exception;

public class BillOverpaymentException extends RuntimeException {
  public BillOverpaymentException(String message) {
    super(message);
  }
}
