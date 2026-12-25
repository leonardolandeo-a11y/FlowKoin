package com.flowkoin.model.category;

import com.flowkoin.model.common.DomainValidation;
import com.flowkoin.model.user.User;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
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

    @Version
    @Column(nullable = false)
    private Long version;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id",nullable = false, updatable = false)
    private User user;

    @NotBlank
    @Size(max = 100)
    @Column(nullable = false,length = 100)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private CategoryType type;

    @Column(name ="is_active", nullable = false)
    private boolean active = true;

    protected Category(){}

    public Category(
            User user,
            String name,
            CategoryType type
    ) {

        this.user = Objects.requireNonNull(user);

        this.name = DomainValidation.requiredText(
                name, "Category name", 100
        );

        this.type = Objects.requireNonNull(type);
    }

    public void rename(String name) {
        this.name = DomainValidation.requiredText(
                name, "Category name", 100
        );
    }

    public void deactivate() {
        this.active = false;
    }

    public void reactivate() {
        this.active = true;
    }
}
