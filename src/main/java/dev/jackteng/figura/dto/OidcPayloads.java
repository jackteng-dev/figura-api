package dev.jackteng.figura.dto;

import jakarta.validation.constraints.*;

public final class OidcPayloads {
    private OidcPayloads(){}
    public record Start(@NotNull @Pattern(regexp="LOGIN|LINK") String intent,@Size(max=1024) String returnTo,
                        @Pattern(regexp=ReviewPayloads.UUID) String deviceId,boolean rememberMe,
                        @Size(max=128) String codeChallenge) implements ReviewPayloads.Strict {}
    public static final class Reauth implements ReviewPayloads.Strict {
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max=128) public String password;
    }
    public static final class Callback implements ReviewPayloads.Strict {
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max=4096) public String code;
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") public String state;
        @com.fasterxml.jackson.annotation.JsonProperty(access=com.fasterxml.jackson.annotation.JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(min=43,max=128) public String codeVerifier;
    }
}
