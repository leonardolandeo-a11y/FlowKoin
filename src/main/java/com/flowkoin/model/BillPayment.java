package com.flowkoin.model;

import jakarta.persistence.*;

import java.util.UUID;

@Entity
@Table(name = "bill_payments")
public class BillPayment {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "bill_id",nullable = false)
    private Bill bill;

    @OneToOne(fetch = FetchType.LAZY,optional = false)
    @JoinColumn(name = "transaction_id",nullable = false,unique = true)
    private Transaction transaction;
}
