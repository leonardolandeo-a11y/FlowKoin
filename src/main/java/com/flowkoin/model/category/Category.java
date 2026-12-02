package com.flowkoin.model.category;

import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import lombok.Getter;

import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "categories",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_category_user_name_type",
                    columnNames = {"user_id","name","type"}
            )
        }
)
@Getter
public class Category {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id",nullable = false)
    private User user;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CategoryType type;

    @Column(name ="is_active", nullable = false)
    private boolean active = true;

    protected Category(){}

    public Category(User user, String name, CategoryType type) {

        this.user = Objects.requireNonNull(user);
        this.name = Objects.requireNonNull(name).strip();
        this.type = Objects.requireNonNull(type);
    }



}
