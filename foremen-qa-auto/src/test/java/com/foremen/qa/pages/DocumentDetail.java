package com.foremen.qa.pages;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Response;
import com.microsoft.playwright.options.WaitForSelectorState;
public final class DocumentDetail {
    private final Page page;
    public DocumentDetail(Page page) {
        this.page = page;
    }
    public Locator container() {
        return page.locator("[data-testid=document-detail]");
    }
    public void waitUntilRendered() {
        container().first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        // The loading branch also renders the `document-detail` container; wait for the loaded state
        // (the status badge appears only once the document query resolves) so callers never assert
        // against the transient spinner. This matters since opening a document now navigates to a new
        // URL (deep link), remounting the detail with a fresh data fetch rather than reusing cache.
        page.locator("[data-testid=document-detail-status]").first()
                .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
    }
    public boolean isRendered() {
        return container().count() > 0 && container().first().isVisible();
    }
    public String statusText() {
        Locator status = page.locator("[data-testid=document-detail-status]");
        if (status.count() == 0) { return ""; }
        String text = status.first().innerText();
        return text == null ? "" : text.trim();
    }
    public boolean isSignersTableShown() {
        Locator signers = page.locator("[data-testid=document-detail-signers]");
        return signers.count() > 0 && signers.first().isVisible();
    }
    public int signerRowCount() {
        return page.locator("[data-testid^='document-signer-']").count();
    }
    public boolean isProgressShown() {
        Locator progress = page.locator("[data-testid=document-detail-progress]");
        return progress.count() > 0 && progress.first().isVisible();
    }
    public String progressText() {
        Locator progress = page.locator("[data-testid=document-detail-progress]");
        if (progress.count() == 0) { return ""; }
        String text = progress.first().innerText();
        return text == null ? "" : text;
    }
    public String detailText() {
        if (container().count() == 0) { return ""; }
        String text = container().first().innerText();
        return text == null ? "" : text;
    }
    public boolean isActionVisible(String action) {
        Locator a = page.locator("[data-testid=action-" + action + "]");
        return a.count() > 0 && a.first().isVisible();
    }
    public boolean isRequestSignaturesVisible() {
        return isActionVisible("request-signatures");
    }
    public boolean isVoidVisible() {
        return isActionVisible("void");
    }
    public boolean isScanVisible() {
        return isActionVisible("scan");
    }
    public boolean isDeclineVisible() {
        return isActionVisible("decline");
    }
    public boolean isDownloadVisible() {
        return isActionVisible("download");
    }
    public int clickVoidAndConfirm() {
        Locator voidBtn = page.locator("[data-testid=action-void]");
        voidBtn.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        voidBtn.first().click();
        Locator confirm = page.locator("[data-testid=void-confirm-submit]");
        confirm.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        Response response = page.waitForResponse(
                r -> r.url().contains("/api/signable-documents/") && r.url().endsWith("/void")
                        && "POST".equalsIgnoreCase(r.request().method()),
                () -> confirm.first().click());
        return response.status();
    }
    public String downloadHref() {
        Locator a = page.locator("[data-testid=action-download]");
        if (a.count() == 0) {
            a = page.locator("[data-testid=document-detail-download]");
        }
        return a.count() == 0 ? null : a.first().getAttribute("href");
    }
    /**
     * Expands the collapsible DRAFT body preview and waits until it is visible. Idempotent: clicks
     * the toggle only when the preview is not already expanded (keyed off the toggle's
     * {@code aria-expanded}), then waits for the preview container to render.
     */
    public void openBodyPreview() {
        // The collapsible body preview was replaced by an always-visible merged document under the
        // "field check" section (DocumentDetail: merged-document-preview / document-stored-body). The
        // legacy toggle is still clicked when a build renders it.
        Locator toggle = page.locator("[data-testid=document-detail-preview-toggle]");
        if (toggle.count() > 0 && !"true".equals(toggle.first().getAttribute("aria-expanded"))) {
            toggle.first().click();
        }
        preview().first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
    }

    private Locator preview() {
        return page.locator("[data-testid=document-detail-preview], [data-testid=merged-document-preview], "
                + "[data-testid=document-stored-body]");
    }

    public boolean isBodyPreviewShown() {
        Locator preview = preview();
        return preview.count() > 0 && preview.first().isVisible();
    }

    public String bodyPreviewText() {
        Locator preview = preview();
        if (preview.count() == 0) {
            return "";
        }
        String text = preview.first().innerText();
        return text == null ? "" : text;
    }
    public boolean isFormFieldsPanelShown() {
        // The signer form-fields panel renders only when the document declares signer fields; the
        // field check (complete / missing) is always shown and carries the fill-the-gaps form.
        Locator panel = page.locator("[data-testid=form-fields-panel], [data-testid=document-fields-complete], "
                + "[data-testid=document-fields-missing]");
        try {
            panel.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        } catch (RuntimeException ignored) {
            // asserted below
        }
        return panel.count() > 0 && panel.first().isVisible();
    }
    public boolean isFormFieldsEmpty() {
        return page.locator("[data-testid=form-fields-empty]").count() > 0;
    }
    public boolean hasFormFieldInput(String key) {
        return page.locator("[data-testid=form-field-input-" + key + "]").count() > 0;
    }
    /** Types a value into a declared form field and clicks save, returning the PUT HTTP status. */
    public int fillFormFieldAndSave(String key, String value) {
        Locator input = page.locator("[data-testid=form-field-input-" + key + "]");
        input.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        input.first().fill(value);
        Locator save = page.locator("[data-testid=form-fields-save]");
        save.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        Response response = page.waitForResponse(
                r -> r.url().endsWith("/form-fields") && "PUT".equalsIgnoreCase(r.request().method()),
                () -> save.first().click());
        return response.status();
    }

    public int requestSignaturesByUserId(long signerUserId) {
        page.locator("[data-testid=action-request-signatures]").first().click();
        Locator uid = page.locator("[data-testid^='request-signatures-user-']");
        uid.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        uid.first().fill(String.valueOf(signerUserId));
        Locator submit = page.locator("[data-testid=request-signatures-submit]");
        Response response = page.waitForResponse(
                r -> r.url().endsWith("/request-signatures")
                        && "POST".equalsIgnoreCase(r.request().method()),
                () -> submit.first().click());
        return response.status();
    }

    // ---- Round 10: sign with every method as the client ----

    private Locator byTestId(String id) {
        return page.locator("[data-testid=" + id + "]");
    }

    public void waitForAction(String action) {
        byTestId("action-" + action).first()
                .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
    }

    public void waitActionGone(String action) {
        byTestId("action-" + action).first()
                .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.HIDDEN));
    }

    public String actionAttr(String testId, String attr) {
        return byTestId(testId).first().getAttribute(attr);
    }

    /** Opens the method selector and picks the option at {@code index} (PRINT=0, TABLET=1, PZ=2). */
    public void pickMethodByIndex(int index) {
        Locator select = byTestId("change-method-select");
        select.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        select.first().click();
        Locator option = page.locator("[role=option]").nth(index);
        option.waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        option.click();
    }

    public String methodSelectText() {
        String t = byTestId("change-method-select").first().innerText();
        return t == null ? "" : t.trim();
    }

    private int postAndWait(String suffix, Runnable click) {
        Response response = page.waitForResponse(
                r -> r.url().contains("/api/signable-documents/") && r.url().endsWith(suffix)
                        && "POST".equalsIgnoreCase(r.request().method()),
                click);
        return response.status();
    }

    /** Scan dialog: pick the evidence file, press the submit button; returns the POST /sign status. */
    public int signViaScanDialog(String name, String mime, byte[] bytes) {
        byTestId("action-scan").first().click();
        byTestId("scan-upload-input").first()
                .setInputFiles(new com.microsoft.playwright.options.FilePayload(name, mime, bytes));
        return postAndWait("/sign", () -> byTestId("scan-upload-submit").first().click());
    }

    /** PZ dialog: upload the signed PDF, press submit; returns the POST /sign-pz status. */
    public int signViaPzDialog(String name, byte[] bytes) {
        byTestId("action-pz").first().click();
        byTestId("pz-sign-dialog").first()
                .waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        page.locator("[data-testid=pz-sign-dialog] input[type=file]").first()
                .setInputFiles(new com.microsoft.playwright.options.FilePayload(name, "application/pdf", bytes));
        return postAndWait("/sign-pz", () -> byTestId("pz-submit").first().click());
    }

    /** Tablet dialog: draw a stroke on the canvas, save; returns the POST /sign-tablet status. */
    public int signViaTabletDialog() {
        byTestId("action-tablet").first().click();
        Locator canvas = byTestId("tablet-parafka-canvas");
        canvas.first().waitFor(new Locator.WaitForOptions().setState(WaitForSelectorState.VISIBLE));
        com.microsoft.playwright.options.BoundingBox box = canvas.first().boundingBox();
        double x = box.x + box.width * 0.2;
        double y = box.y + box.height * 0.5;
        page.mouse().move(x, y);
        page.mouse().down();
        for (int i = 1; i <= 12; i++) {
            page.mouse().move(x + i * box.width * 0.05, y + ((i % 2 == 0) ? 15 : -15));
        }
        page.mouse().up();
        return postAndWait("/sign-tablet", () -> byTestId("tablet-parafka-submit").first().click());
    }
}
