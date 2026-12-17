package com.bynexlabs.bankingbackend.models;

import com.bynexlabs.bankingbackend.constant.GL_Category;
import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDateTime;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@Entity
@Table(name = "gl_account")
public class GLAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private int id;

    @Column(name = "account_code", unique = true, nullable = false)
    private String accountCode;

    @Column(name = "name", nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(name = "category")
    private GL_Category category;

    @Column(name = "created_at")
    private LocalDateTime createdAt;

    /** Header accounts only group other accounts in reports; nothing is ever posted to them (V33). */
    @Column(name = "is_header", nullable = false)
    private boolean header;
}
