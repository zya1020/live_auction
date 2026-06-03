package com.auction.auctionbackend.domain.auction;

import com.auction.auctionbackend.domain.auction.dto.AuctionResponse;
import com.auction.auctionbackend.error.ApiResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/auction")
public class AuctionPublicController {

    @Autowired AuctionService auctionService;

    @GetMapping
    public ApiResponse<List<AuctionResponse>> list(@RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "20") int size) {
        return ApiResponse.ok(auctionService.list(page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<AuctionResponse> get(@PathVariable Long id) {
        return ApiResponse.ok(auctionService.get(id));
    }
}
