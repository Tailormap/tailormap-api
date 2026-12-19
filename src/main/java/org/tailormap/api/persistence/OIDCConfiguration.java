/*
 * Copyright (C) 2023 B3Partners B.V.
 *
 * SPDX-License-Identifier: MIT
 */
package org.tailormap.api.persistence;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Version;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.apache.commons.lang3.StringUtils;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.envers.Audited;
import org.hibernate.type.SqlTypes;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;
import org.tailormap.api.persistence.listener.EntityEventPublisher;

@Audited
@Entity
@EntityListeners({EntityEventPublisher.class, AuditingEntityListener.class})
public class OIDCConfiguration extends AuditMetadata {
  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Version
  private Long version;

  @NotNull private String name;

  @NotNull private String clientId;

  /**
   * Accepted in requests but never returned, like Microsoft Entra only shows the first characters of a secret once it
   * is saved (see {@link #getClientSecretHint()}). An empty value on update keeps the stored secret (see
   * {@link #setClientSecretFromRequest(String)}).
   */
  @JsonProperty(access = JsonProperty.Access.WRITE_ONLY)
  private String clientSecret;

  private LocalDate clientSecretExpiry;

  @NotNull private String issuerUrl;

  @NotNull private String userNameAttribute;

  private String status;

  private UUID image;

  @JdbcTypeCode(SqlTypes.JSON)
  @Column(columnDefinition = "jsonb")
  private List<String> defaultAuthorities;

  private String rolesClaimFilterRegex;

  private boolean disableAutomaticGroupCreation;

  public Long getId() {
    return id;
  }

  public OIDCConfiguration setId(Long id) {
    this.id = id;
    return this;
  }

  public Long getVersion() {
    return version;
  }

  public OIDCConfiguration setVersion(Long version) {
    this.version = version;
    return this;
  }

  public String getName() {
    return name;
  }

  public OIDCConfiguration setName(String name) {
    this.name = name;
    return this;
  }

  public String getClientId() {
    return clientId;
  }

  public OIDCConfiguration setClientId(String clientId) {
    this.clientId = clientId;
    return this;
  }

  public String getClientSecret() {
    return clientSecret;
  }

  public OIDCConfiguration setClientSecret(String clientSecret) {
    this.clientSecret = clientSecret;
    return this;
  }

  /**
   * The first characters of the client secret, so an admin can recognize which secret is stored, like Microsoft Entra
   * shows them.
   *
   * @return the first 3 characters of the client secret, or null when there is no client secret
   */
  @JsonProperty(access = JsonProperty.Access.READ_ONLY)
  public String getClientSecretHint() {
    return StringUtils.isEmpty(clientSecret) ? null : StringUtils.left(clientSecret, 3);
  }

  /**
   * Sets the client secret from a request. The client can't send the stored secret back because it is never returned,
   * so an empty value keeps it: Spring Data REST applies a PATCH to the entity loaded from the database.
   */
  @SuppressWarnings("PMD.UnusedPrivateMethod") // used by Jackson
  @JsonSetter("clientSecret")
  private void setClientSecretFromRequest(String clientSecret) {
    if (StringUtils.isNotEmpty(clientSecret)) {
      this.clientSecret = clientSecret;
    }
  }

  public LocalDate getClientSecretExpiry() {
    return clientSecretExpiry;
  }

  public OIDCConfiguration setClientSecretExpiry(LocalDate clientSecretExpiry) {
    this.clientSecretExpiry = clientSecretExpiry;
    return this;
  }

  public String getIssuerUrl() {
    return issuerUrl;
  }

  public OIDCConfiguration setIssuerUrl(String issuerUrl) {
    this.issuerUrl = issuerUrl;
    return this;
  }

  public String getUserNameAttribute() {
    return userNameAttribute;
  }

  public OIDCConfiguration setUserNameAttribute(String userNameAttribute) {
    this.userNameAttribute = userNameAttribute;
    return this;
  }

  public String getStatus() {
    return status;
  }

  public OIDCConfiguration setStatus(String status) {
    this.status = status;
    return this;
  }

  public UUID getImage() {
    return image;
  }

  public OIDCConfiguration setImage(UUID image) {
    this.image = image;
    return this;
  }

  public List<String> getDefaultAuthorities() {
    return defaultAuthorities;
  }

  public OIDCConfiguration setDefaultAuthorities(List<String> defaultAuthorities) {
    this.defaultAuthorities = defaultAuthorities;
    return this;
  }

  public String getRolesClaimFilterRegex() {
    return rolesClaimFilterRegex;
  }

  public OIDCConfiguration setRolesClaimFilterRegex(String rolesClaimFilter) {
    this.rolesClaimFilterRegex = rolesClaimFilter;
    return this;
  }

  public boolean isDisableAutomaticGroupCreation() {
    return disableAutomaticGroupCreation;
  }

  public OIDCConfiguration setDisableAutomaticGroupCreation(boolean disableAutomaticGroupCreation) {
    this.disableAutomaticGroupCreation = disableAutomaticGroupCreation;
    return this;
  }
}
