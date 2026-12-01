package com.auction.system.web.rest;

import com.auction.system.service.BiddingService;
import com.auction.system.service.dto.PlaceBidMessageDTO;
import java.security.Principal;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.stereotype.Controller;

@Controller
public class BiddingWebSocketController {

    private final BiddingService biddingService;

    public BiddingWebSocketController(BiddingService biddingService) {
        this.biddingService = biddingService;
    }

    @MessageMapping("/auction/{auctionId}/bid")
    public void placeBid(
        @DestinationVariable("auctionId") Long auctionId,
        Principal principal,
        @Payload PlaceBidMessageDTO payload
    ) {
        biddingService.placeBidRealtime(auctionId, principal, payload);
    }
}
