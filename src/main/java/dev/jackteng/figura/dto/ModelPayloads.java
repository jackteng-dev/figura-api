package dev.jackteng.figura.dto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import jakarta.validation.constraints.*;
import java.time.LocalDateTime;
import java.util.List;

public final class ModelPayloads {
    private ModelPayloads() {}
    public enum Source { OFFICIAL,LICENSED,SELF_MADE,AI_GENERATED }
    public record Upload(@NotBlank String requestId,@NotNull Source sourceType,
        @Size(max=200) String licenseName,@Size(max=1000) String licenseUrl,@Size(max=1000) String attribution,
        @NotNull Boolean aiGenerated,@Size(max=2000) String note) {
        @JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}
    }
    public record Patch(@NotBlank String requestId,@NotNull @Min(1) Integer expectedVersion,
        @NotNull Source sourceType,@Size(max=200) String licenseName,@Size(max=1000) String licenseUrl,
        @Size(max=1000) String attribution,@NotNull Boolean aiGenerated,@NotNull Boolean realScale,
        @NotNull Boolean arEnabled,@NotNull Boolean rightsConfirmed,@Size(max=2000) String note) {
        @JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}
    }
    public record Command(@NotBlank String requestId,@NotNull @Min(1) Integer expectedVersion) {
        @JsonAnySetter public void unknown(String k,Object v){throw new IllegalArgumentException("不支援的欄位");}
    }
    public record View(String id,String productId,int versionNo,int version,String status,int sizeBytes,
        int triangleCount,int vertexCount,int imageCount,Source sourceType,String licenseName,String licenseUrl,
        String attribution,boolean aiGenerated,boolean realScale,boolean arEnabled,Integer rightsConfirmedBy,
        LocalDateTime rightsConfirmedAt,String note,int createdBy,LocalDateTime createdAt,LocalDateTime updatedAt) {}
    public record PublicModel(String id,String url,int sizeBytes,boolean aiGenerated,Source sourceType,
        String attribution,String licenseName,String licenseUrl,boolean arEnabled,List<String> notices) {}
    public record Event(String requestId,int actorId,String actorUsername,String productId,String modelId,
        String action,int beforeVersion,int afterVersion,String fingerprint,String note,String retiredModelId,
        Integer retiredBeforeVersion,Integer retiredAfterVersion,LocalDateTime createdAt) {}
    public record Applied(Event event,View current,boolean replayed) {}
}
