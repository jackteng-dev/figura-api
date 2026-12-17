package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class MobileAuthPayloads {
    private MobileAuthPayloads() {}
    public record Refresh(@JsonProperty(access=JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max=4096) String refreshToken) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("不支援的欄位");}
        @Override public String toString(){return "MobileRefresh[credentials hidden]";}
    }
    /** Logout; optional own push device IDs (this app install) to disable in the same request. */
    public record Logout(@JsonProperty(access=JsonProperty.Access.WRITE_ONLY) @NotBlank @Size(max=4096) String refreshToken,
                         @Size(max=10) java.util.List<@Size(max=36) String> pushDeviceIds) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("不支援的欄位");}
        @Override public String toString(){return "MobileLogout[credentials hidden]";}
    }
    /** Web logout body (optional): this browser's own push device IDs to disable. */
    public record WebLogout(@Size(max=10) java.util.List<@Size(max=36) String> pushDeviceIds) {
        @JsonAnySetter public void unknown(String name,Object value){throw new IllegalArgumentException("不支援的欄位");}
    }
    public record Tokens(String accessToken,String refreshToken,long expiresIn,CustomerPayloads.View customer) {
        @Override public String toString(){return "MobileTokens[credentials hidden]";}
    }
}
