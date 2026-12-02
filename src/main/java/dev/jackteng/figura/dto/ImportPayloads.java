package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import static dev.jackteng.figura.dto.FinancePayloads.UUID;

public final class ImportPayloads {
    private ImportPayloads() {}
    public interface Strict {
        @JsonAnySetter default void unknown(String key,Object value) {throw new IllegalArgumentException("不支援的欄位: "+key);}
    }
    public record Confirm(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion,
                          @NotNull Boolean acknowledgeDuplicate) implements Strict {}
    public record Cancel(@NotBlank @Pattern(regexp=UUID) String requestId,@NotNull @Min(1) Integer expectedVersion) implements Strict {}
}
