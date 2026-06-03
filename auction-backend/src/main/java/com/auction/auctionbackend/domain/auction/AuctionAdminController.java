package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest;
import com.auction.auctionbackend.error.ApiResponse;
import com.auction.auctionbackend.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/admin/auction")
public class AuctionAdminController {

    @Autowired AuctionService auctionService;

    @PostMapping
    public ApiResponse<AuctionResponse> create(@CurrentUser Long userId,
                                               @RequestBody @Valid CreateAuctionRequest req) {
        return ApiResponse.ok(auctionService.create(userId, req));
    }

    @PutMapping("/{id}")
    public ApiResponse<AuctionResponse> modify(@CurrentUser Long userId,
                                               @PathVariable Long id,
                                               @RequestBody ModifyAuctionRequest req) {
        return ApiResponse.ok(auctionService.modify(userId, id, req));
    }

    /**
     * Host-initiated cancel (plan Task 3.4). Body shape:
     * <pre>{ "reason": "异常下架" }</pre>
     * The {@code reason} is optional and forwarded into the
     * {@code AuctionCancelledEvent} for the broadcast envelope.
     */
    @PostMapping("/{id}/cancel")
    public ApiResponse<Void> cancel(@CurrentUser Long userId,
                                    @PathVariable Long id,
                                    @RequestBody(required = false) Map<String, String> body) {
        String reason = body == null ? null : body.getOrDefault("reason", "主播取消");
        auctionService.cancel(userId, id, reason);
        return ApiResponse.ok(null);
    }
}
