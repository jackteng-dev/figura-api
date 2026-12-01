package dev.jackteng.figura.config;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModelObjectStoreTest {
    @Test void s3RequestUsesInclusiveRangeAndReturnsStreamWithoutDownloadingBytes()throws Exception {
        var s3=mock(S3Client.class);
        var response=new ResponseInputStream<GetObjectResponse>(GetObjectResponse.builder().contentLength(1L).build(),new java.io.ByteArrayInputStream(new byte[]{42}));
        when(s3.getObject(any(GetObjectRequest.class))).thenReturn(response);
        var store=new ImageStorageConfig().enabled(s3,"figura-images",false);
        try(var input=store.getRange("models/private.glb",10,10)){assertSame(response,input);assertEquals(42,input.read());assertEquals(-1,input.read());}
        var request=org.mockito.ArgumentCaptor.forClass(GetObjectRequest.class);verify(s3).getObject(request.capture());
        assertEquals("bytes=10-10",request.getValue().range());assertEquals("figura-images",request.getValue().bucket());assertEquals("models/private.glb",request.getValue().key());verifyNoMoreInteractions(s3);
    }
    @Test void disabledStoreDoesNotProvideRangeFallbackToFullGet(){assertThrows(org.springframework.web.server.ResponseStatusException.class,()->new ImageStorageConfig().disabled().getRange("key",0,0));}
}
