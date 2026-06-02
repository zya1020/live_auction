package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.domain.auction.dto.CreateAuctionRequest;
import com.auction.auctionbackend.domain.auction.dto.ModifyAuctionRequest;
import com.auction.auctionbackend.error.ApiResponse;
import com.auction.auctionbackend.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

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
}
