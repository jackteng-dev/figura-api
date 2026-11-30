package dev.jackteng.figura.controller;

import dev.jackteng.figura.dto.ReviewPayloads.*;
import dev.jackteng.figura.pojo.*;
import dev.jackteng.figura.service.ReviewService;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import java.util.*;

@RestController
public class ReviewController {
    private final ReviewService reviews;
    public ReviewController(ReviewService reviews) {this.reviews=reviews;}
    @GetMapping("/catalog/products/{product}/reviews") public Result<?> list(@PathVariable String product,@RequestParam(defaultValue="1") int page) {return Result.success(reviews.publicList(product,page));}
    @GetMapping("/catalog/reviews/{id}/images/{position}") public ResponseEntity<byte[]> image(@PathVariable String id,@PathVariable int position) {var c=reviews.image(id,position);return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(c.type())).body(c.bytes());}
    @GetMapping({"/customer/reviews","/mobile/customer/reviews"}) public Result<?> own(@AuthenticationPrincipal CustomerPrincipal p) {return Result.success(reviews.own(p.id()));}
    @PutMapping({"/customer/reviews/products/{product}","/mobile/customer/reviews/products/{product}"}) public Result<?> write(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String product,@Valid @RequestBody Write in) {return Result.success(reviews.write(p.id(),product,in));}
    @DeleteMapping({"/customer/reviews/{id}","/mobile/customer/reviews/{id}"}) public Result<?> delete(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@Valid @RequestBody Command in) {return Result.success(reviews.delete(p.id(),id,in));}
    @PostMapping(value={"/customer/reviews/{id}/images","/mobile/customer/reviews/{id}/images"},consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<?> upload(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@Valid @RequestPart Command command,@RequestPart MultipartFile file) {return Result.success(reviews.upload(p.id(),id,command,file));}
    @GetMapping({"/customer/reviews/{id}/images/{position}","/mobile/customer/reviews/{id}/images/{position}"})
    public ResponseEntity<byte[]> ownImage(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@PathVariable int position) {var c=reviews.ownImage(p.id(),id,position);return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"private, no-store").contentType(MediaType.parseMediaType(c.type())).body(c.bytes());}
    @DeleteMapping({"/customer/reviews/{id}/images/{position}","/mobile/customer/reviews/{id}/images/{position}"}) public Result<?> removeImage(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@PathVariable int position,@Valid @RequestBody Command in) {return Result.success(reviews.deleteImage(p.id(),id,position,in));}
    @PutMapping({"/customer/reviews/{id}/vote","/mobile/customer/reviews/{id}/vote"}) public Result<?> vote(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@Valid @RequestBody Vote in) {return Result.success(reviews.vote(p.id(),id,in));}
    @PostMapping({"/customer/reviews/{id}/reports","/mobile/customer/reviews/{id}/reports"}) public Result<?> report(@AuthenticationPrincipal CustomerPrincipal p,@PathVariable String id,@Valid @RequestBody Report in) {return Result.success(reviews.report(p.id(),id,in));}
    @GetMapping("/admin/reviews") public Result<?> staff(@RequestParam(required=false) String status) {return Result.success(reviews.staffList(status));}
    @GetMapping("/admin/review-reports") public Result<?> reports() {return Result.success(reviews.reports());}
    @GetMapping("/admin/reviews/{id}") public Result<?> detail(@PathVariable String id) {return Result.success(reviews.staffDetail(id));}
    @GetMapping("/admin/reviews/{id}/images/{position}") public ResponseEntity<byte[]> staffImage(@PathVariable String id,@PathVariable int position) {var c=reviews.staffImage(id,position);return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL,"private, no-store").contentType(MediaType.parseMediaType(c.type())).body(c.bytes());}
    @PostMapping("/admin/reviews/{id}/moderation") public Result<?> moderate(@PathVariable String id,@Valid @RequestBody Moderate in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(reviews.moderate(id,in,actor));}
    @PutMapping("/admin/reviews/{id}/reply") public Result<?> reply(@PathVariable String id,@Valid @RequestBody Reply in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(reviews.reply(id,in,actor));}
    @PostMapping("/admin/reviews/{id}/reports/{report}/handle") public Result<?> handle(@PathVariable String id,@PathVariable String report,@Valid @RequestBody Handle in,@AuthenticationPrincipal CustomUserDetails actor) {return Result.success(reviews.handle(id,report,in,actor));}
}
