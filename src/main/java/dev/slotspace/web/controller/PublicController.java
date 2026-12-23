package dev.slotspace.web.controller;

import dev.slotspace.domain.Warehouse;
import dev.slotspace.domain.enums.WarehouseStatus;
import dev.slotspace.repository.FacilityRepository;
import dev.slotspace.repository.GoodsCategoryRepository;
import dev.slotspace.repository.WarehouseRepository;
import dev.slotspace.service.PlatformStatsService;
import dev.slotspace.service.WarehouseCardAssembler;
import dev.slotspace.security.CurrentUser;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.util.List;

/** Pages anyone can read without signing in. */
@Controller
public class PublicController {

    private final PlatformStatsService stats;
    private final WarehouseRepository warehouses;
    private final GoodsCategoryRepository goodsCategories;
    private final FacilityRepository facilities;
    private final WarehouseCardAssembler cards;

    public PublicController(PlatformStatsService stats,
                            WarehouseRepository warehouses,
                            GoodsCategoryRepository goodsCategories,
                            FacilityRepository facilities,
                            WarehouseCardAssembler cards) {
        this.stats = stats;
        this.warehouses = warehouses;
        this.goodsCategories = goodsCategories;
        this.facilities = facilities;
        this.cards = cards;
    }

    @GetMapping("/")
    public String home(Model model) {
        model.addAttribute("stats", stats.snapshot());
        List<Warehouse> featured = warehouses.findByStatus(
                WarehouseStatus.VERIFIED,
                PageRequest.of(0, 6, Sort.by(Sort.Direction.DESC, "verifiedAt"))).getContent();
        model.addAttribute("featured",
                cards.cards(featured, CurrentUser.id().orElse(null)));
        return "public/index";
    }

    @GetMapping("/about")
    public String about() {
        return "public/about";
    }

    @GetMapping("/how-it-works")
    public String howItWorks(Model model) {
        model.addAttribute("goodsCategories", goodsCategories.findByActiveTrueOrderByNameAsc());
        return "public/how-it-works";
    }

    @GetMapping("/pricing")
    public String pricing() {
        return "public/pricing";
    }

    @GetMapping("/contact")
    public String contact() {
        return "public/contact";
    }

    @GetMapping("/faq")
    public String faq() {
        return "public/faq";
    }

    @GetMapping("/privacy")
    public String privacy() {
        return "public/privacy";
    }

    @GetMapping("/terms")
    public String terms() {
        return "public/terms";
    }
}
