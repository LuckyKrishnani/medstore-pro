package com.medstore.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

public class Medicine {
    private long       id;
    private String     barcode;
    private String     name;
    private String     genericName;
    private String     manufacturer;
    private int        categoryId;
    private String     categoryName;       // JOIN convenience
    private String     unit;
    private BigDecimal purchasePrice;
    private BigDecimal salePrice;
    private BigDecimal mrp;
    private BigDecimal taxPercent;
    private BigDecimal discountPercent;
    private BigDecimal stockQuantity;
    private BigDecimal minimumStock;
    private LocalDate  expiryDate;
    private String     batchNumber;
    private String     rackLocation;
    private String     branchCode;      // branch that holds this stock row
    private boolean    active;
    private int        packSize;           // how many tablets/units in one pack/strip
    private BigDecimal looseSalePrice;     // price per single tablet when selling loose
    private boolean    loose;              // old loose-tablet flag: no longer used for selling
    private int        stripsPerPack = 1;  // strips in one pack (box), e.g. 10
    private boolean    sellByStrip;        // may be sold by the strip; false = whole packs only
    private Integer    unitsPerStrip;      // tablets in one strip (for information and printing)
    // ── Extended fields ───────────────────────────────────────────────────────
    private long       supplierId;
    private String     supplierName;       // JOIN convenience
    private boolean    fridge;             // requires cold storage
    private int        cartonSize;         // units per carton from supplier
    private BigDecimal purchaseDiscount;   // default purchase discount %
    private int        bonusThreshold;     // buy X get bonus (0 = no scheme)
    private int        bonusQty;           // free units in bonus
    private boolean    controlled;         // scheduled drug: sale needs a register entry
    /** Stock in batches that are not expired (server-computed, read-only). */
    private BigDecimal sellableQuantity;
    /** Registered from the built-in catalogue and never stocked yet. */
    private boolean fromCatalog;
    /** Edit forms: the stock shown when the form was opened (detects edits made on stale data). */
    private BigDecimal stockAsLoaded;
    /** Earliest expiry among sellable batches (server-computed, read-only). */
    private LocalDate  nextSellableExpiry;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // ── convenience ──────────────────────────────────────────────────────────

    public boolean isLowStock() {
        return stockQuantity != null && minimumStock != null && !fromCatalog
            && stockQuantity.compareTo(minimumStock) <= 0;
    }

    public boolean isExpiringSoon(int days) {
        return expiryDate != null
            && !expiryDate.isBefore(LocalDate.now())
            && expiryDate.isBefore(LocalDate.now().plusDays(days));
    }

    public boolean isExpired() {
        return expiryDate != null && expiryDate.isBefore(LocalDate.now());
    }

    // ── getters / setters ─────────────────────────────────────────────────────

    public long       getId()              { return id; }
    public void       setId(long id)       { this.id = id; }

    public String     getBarcode()         { return barcode; }
    public void       setBarcode(String b) { this.barcode = b; }

    public String     getName()            { return name; }
    public void       setName(String n)    { this.name = n; }

    public String     getGenericName()     { return genericName; }
    public void       setGenericName(String g){ this.genericName = g; }

    public String     getManufacturer()    { return manufacturer; }
    public void       setManufacturer(String m){ this.manufacturer = m; }

    public int        getCategoryId()      { return categoryId; }
    public void       setCategoryId(int c) { this.categoryId = c; }

    public String     getCategoryName()    { return categoryName; }
    public void       setCategoryName(String c){ this.categoryName = c; }

    public String     getUnit()            { return unit; }
    public void       setUnit(String u)    { this.unit = u; }

    public BigDecimal getPurchasePrice()   { return purchasePrice; }
    public void       setPurchasePrice(BigDecimal p){ this.purchasePrice = p; }

    public BigDecimal getSalePrice()       { return salePrice; }
    public void       setSalePrice(BigDecimal s){ this.salePrice = s; }

    public BigDecimal getMrp()             { return mrp; }
    public void       setMrp(BigDecimal m) { this.mrp = m; }

    public BigDecimal getTaxPercent()      { return taxPercent; }
    public void       setTaxPercent(BigDecimal t){ this.taxPercent = t; }

    public BigDecimal getDiscountPercent() { return discountPercent; }
    public void       setDiscountPercent(BigDecimal d){ this.discountPercent = d; }

    public BigDecimal getStockQuantity()   { return stockQuantity; }
    public void       setStockQuantity(BigDecimal s){ this.stockQuantity = s; }

    public BigDecimal getMinimumStock()    { return minimumStock; }
    public void       setMinimumStock(BigDecimal m){ this.minimumStock = m; }

    public LocalDate  getExpiryDate()      { return expiryDate; }
    public void       setExpiryDate(LocalDate e){ this.expiryDate = e; }

    public String     getBatchNumber()     { return batchNumber; }
    public void       setBatchNumber(String b){ this.batchNumber = b; }

    public String     getRackLocation()    { return rackLocation; }
    public void       setRackLocation(String r){ this.rackLocation = r; }

    public boolean    isActive()           { return active; }
    public void       setActive(boolean a) { this.active = a; }

    public int        getPackSize()        { return packSize; }
    public void       setPackSize(int p)   { this.packSize = p <= 0 ? 1 : p; }

    public BigDecimal getLooseSalePrice()  { return looseSalePrice; }
    public void       setLooseSalePrice(BigDecimal l){ this.looseSalePrice = l; }

    public boolean    isLoose()            { return loose; }
    public void       setLoose(boolean l)  { this.loose = l; }

    public int        getStripsPerPack()   { return stripsPerPack; }
    public void       setStripsPerPack(int s) { this.stripsPerPack = s <= 0 ? 1 : s; }
    public boolean    isSellByStrip()      { return sellByStrip; }
    public void       setSellByStrip(boolean b) { this.sellByStrip = b; }
    public Integer    getUnitsPerStrip()   { return unitsPerStrip; }
    public void       setUnitsPerStrip(Integer u) { this.unitsPerStrip = u; }
    /** Strips per pack for stock: stripsPerPack when sold by strip, else 1 (pack only). */
    public int        perPack()            { return SaleUnits.perPack(sellByStrip, stripsPerPack); }
    /** Stock as "2 packs + 8 strips". */
    public String     stockText()          { return SaleUnits.describe(stockQuantity, perPack()); }

    public long       getSupplierId()        { return supplierId; }
    public void       setSupplierId(long s)  { this.supplierId = s; }

    public String     getSupplierName()      { return supplierName; }
    public void       setSupplierName(String s){ this.supplierName = s; }

    public boolean    isControlled()         { return controlled; }
    public void       setControlled(boolean c){ this.controlled = c; }

    public BigDecimal getSellableQuantity()  { return sellableQuantity; }
    public void       setSellableQuantity(BigDecimal q){ this.sellableQuantity = q; }
    public boolean    isFromCatalog()        { return fromCatalog; }
    public void       setFromCatalog(boolean v) { this.fromCatalog = v; }
    public BigDecimal getStockAsLoaded()     { return stockAsLoaded; }
    public void       setStockAsLoaded(BigDecimal q) { this.stockAsLoaded = q; }

    public LocalDate  getNextSellableExpiry(){ return nextSellableExpiry; }
    public void       setNextSellableExpiry(LocalDate d){ this.nextSellableExpiry = d; }

    public boolean    isFridge()             { return fridge; }
    public void       setFridge(boolean f)   { this.fridge = f; }

    public int        getCartonSize()        { return cartonSize; }
    public void       setCartonSize(int c)   { this.cartonSize = c; }

    public BigDecimal getPurchaseDiscount()  { return purchaseDiscount; }
    public void       setPurchaseDiscount(BigDecimal d){ this.purchaseDiscount = d; }

    public int        getBonusThreshold()    { return bonusThreshold; }
    public void       setBonusThreshold(int t){ this.bonusThreshold = t; }

    public int        getBonusQty()          { return bonusQty; }
    public void       setBonusQty(int b)     { this.bonusQty = b; }

    public LocalDateTime getCreatedAt()    { return createdAt; }
    public void       setCreatedAt(LocalDateTime c){ this.createdAt = c; }

    public LocalDateTime getUpdatedAt()    { return updatedAt; }
    public void       setUpdatedAt(LocalDateTime u){ this.updatedAt = u; }

    @Override
    public String toString() { return name + " [" + barcode + "]"; }

    public String getBranchCode()           { return branchCode; }
    public void   setBranchCode(String code) { this.branchCode = code; }

    /** Stock in batches past their expiry (not sellable, not counted in stockQuantity). */
    private BigDecimal expiredQuantity = BigDecimal.ZERO;
    public BigDecimal getExpiredQuantity()          { return expiredQuantity; }
    public void   setExpiredQuantity(BigDecimal v)  { this.expiredQuantity = v == null ? BigDecimal.ZERO : v; }
}
