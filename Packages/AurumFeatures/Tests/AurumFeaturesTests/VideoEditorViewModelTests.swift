import XCTest
@testable import AurumFeatures
import AurumCore
import AurumServices

/// Editing operations only: `buildsPreview: false` keeps AVFoundation out.
@MainActor
final class VideoEditorViewModelTests: XCTestCase {
    func makeModel(clips: [Clip]? = nil, entitlement: Entitlement = .free) throws -> (VideoEditorViewModel, AppDependencies) {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog(), entitlement: entitlement)
        var project = VideoProject()
        let source = SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 1080, height: 1920))
        for clip in clips ?? [
            Clip(kind: .video, source: source, sourceDuration: 6),
            Clip(kind: .video, source: source, sourceDuration: 4),
            Clip.photo(source, duration: 3)
        ] {
            project.append(clip)
        }
        let model = VideoEditorViewModel(project: project, deps: deps, entitlement: { entitlement }, buildsPreview: false)
        return (model, deps)
    }

    func testStartsWithFirstClipSelectedAndNothingToUndo() throws {
        let (model, _) = try makeModel()
        XCTAssertEqual(model.selectedClipID, model.project.clips.first?.id)
        XCTAssertFalse(model.canUndo)
        XCTAssertEqual(model.duration, 13, accuracy: 1e-9)
    }

    func testSplitAtPlayheadIsOneUndoStep() throws {
        let (model, _) = try makeModel()
        model.seek(to: 2)
        XCTAssertTrue(model.splitAtPlayhead())
        XCTAssertEqual(model.project.clips.count, 4)
        XCTAssertEqual(model.project.clips[0].duration, 2, accuracy: 1e-9)
        XCTAssertEqual(model.project.clips[1].duration, 4, accuracy: 1e-9)
        XCTAssertEqual(model.duration, 13, accuracy: 1e-9)
        model.undo()
        XCTAssertEqual(model.project.clips.count, 3)
        model.redo()
        XCTAssertEqual(model.project.clips.count, 4)
    }

    func testEditsAreKeptAndReopenWhereTheyWereLeft() async throws {
        let (model, deps) = try makeModel()
        model.setAspect(.square)
        model.seek(to: 7)
        model.selectClip(model.project.clips[1].id)
        model.close()
        await model.draftIsWritten()
        let draft = try await deps.videoDrafts.load(id: model.project.id)
        XCTAssertEqual(draft.project.clips, model.project.clips)
        XCTAssertEqual(draft.project.aspect, .square)
        let again = VideoEditorViewModel(draft: draft, deps: deps, entitlement: { .free }, buildsPreview: false)
        XCTAssertEqual(again.playhead, 7, accuracy: 1e-9)
        XCTAssertEqual(again.selectedClipID, model.project.clips[1].id)
        let listed = await deps.videoDrafts.list()
        XCTAssertEqual(listed.map(\.duration), [13])
    }

    func testAVideoWaitsUntilItIsPrinted() throws {
        let summary = VideoDraftSummary(id: UUID(), templateID: nil, lookID: nil, modifiedAt: Date(timeIntervalSince1970: 100), duration: 9, thumbnailURL: nil)
        let work = UnfinishedWork(summary, title: "T")
        func print(_ t: Double) -> PrintSummary {
            PrintSummary(record: PrintRecord(createdAt: Date(timeIntervalSince1970: t), kind: PrintRecord.video, documentID: summary.id, width: 1, height: 1), thumbnailURL: nil)
        }
        XCTAssertEqual(UnfinishedWork.list(drafts: [], others: [work], prints: [print(99)]).map(\.duration), [9])
        XCTAssertTrue(UnfinishedWork.list(drafts: [], others: [work], prints: [print(100)]).isEmpty)
    }

    func testSplitTooCloseToAnEdgeDoesNothing() throws {
        let (model, _) = try makeModel()
        model.seek(to: 0.05)
        XCTAssertFalse(model.splitAtPlayhead())
        XCTAssertFalse(model.canUndo)
    }

    func testTrimDragIsOneUndoStep() throws {
        let (model, _) = try makeModel()
        model.beginInteraction()
        for end in stride(from: 6.0, through: 3.0, by: -0.5) { model.trimSelected(start: 1, end: end) }
        model.endInteraction()
        XCTAssertEqual(model.project.clips[0].trimStart, 1, accuracy: 1e-9)
        XCTAssertEqual(model.project.clips[0].trimEnd, 3, accuracy: 1e-9)
        model.undo()
        XCTAssertEqual(model.project.clips[0].trimEnd, 6, accuracy: 1e-9)
        XCTAssertFalse(model.canUndo)
    }

    func testSpeedReverseAndVolumeApplyToSelectedClip() throws {
        let (model, _) = try makeModel()
        model.setSpeed(2)
        model.toggleReverse()
        model.setVolume(0.25)
        let clip = try XCTUnwrap(model.selectedClip)
        XCTAssertEqual(clip.speed, 2)
        XCTAssertTrue(clip.isReversed)
        XCTAssertEqual(clip.volume, 0.25, accuracy: 1e-9)
        XCTAssertEqual(clip.duration, 3, accuracy: 1e-9)
    }

    func testPhotosCannotBeReversed() throws {
        let (model, _) = try makeModel()
        model.selectClip(model.project.clips[2].id)
        model.toggleReverse()
        XCTAssertFalse(model.project.clips[2].isReversed)
        XCTAssertFalse(model.isToolAvailable(.reverse))
    }

    func testMoveAndDeleteKeepTheFirstClipWithoutATransition() throws {
        let (model, _) = try makeModel()
        model.selectClip(model.project.clips[1].id)
        model.setTransition(.dissolve)
        XCTAssertEqual(model.project.clips[1].transitionIn, .dissolve(duration: TransitionChoice.defaultDuration))
        let first = model.project.clips[0].id
        model.selectClip(first)
        model.deleteSelectedClip()
        XCTAssertEqual(model.project.clips.count, 2)
        XCTAssertEqual(model.project.clips[0].transitionIn, .cut)
        XCTAssertFalse(model.project.clips.contains { $0.id == first })
        XCTAssertNotNil(model.selectedClipID)

        let last = model.project.clips[1].id
        model.selectClip(last)
        model.moveSelectedClip(by: -1)
        XCTAssertEqual(model.project.clips[0].id, last)
    }

    func testTheLastClipCannotBeDeleted() throws {
        let source = SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 10, height: 10))
        let (model, _) = try makeModel(clips: [Clip.photo(source)])
        XCTAssertFalse(model.canDeleteClip)
        model.deleteSelectedClip()
        XCTAssertEqual(model.project.clips.count, 1)
    }

    func testFirstClipHasNoTransition() throws {
        let (model, _) = try makeModel()
        model.setTransition(.zoom)
        XCTAssertEqual(model.project.clips[0].transitionIn, .cut)
        XCTAssertFalse(model.canUndo)
    }

    func testLookGradesTheWholeVideoAndTappingAgainRemovesIt() throws {
        let (model, deps) = try makeModel()
        let look = try XCTUnwrap(deps.catalog.looks.first)
        model.selectLook(look.id)
        XCTAssertEqual(model.activeLook?.lookID, look.id)
        model.setLookIntensity(0.4)
        XCTAssertEqual(model.activeLook?.intensity ?? 0, 0.4, accuracy: 1e-9)
        model.selectLook(look.id)
        XCTAssertNil(model.activeLook)
        XCTAssertTrue(model.project.operations.isEmpty)
    }

    // MARK: Text

    func words(_ layer: TimedLayer?) -> TextOverlay? {
        guard case .text(let text)? = layer?.overlay.content else { return nil }
        return text
    }

    func testTextStartsEmptyAtThePlayheadAndIsOneUndoStepWithItsWords() throws {
        let (model, _) = try makeModel()
        model.seek(to: 4)
        model.addText()
        let layer = try XCTUnwrap(model.selectedLayer)
        XCTAssertEqual(words(layer)?.text, "")
        XCTAssertEqual(layer.start, 4, accuracy: 1e-9)
        XCTAssertEqual(layer.end, 7, accuracy: 1e-9)
        XCTAssertTrue(model.canUndo)
        for typed in ["B", "Bo", "Bonsoir"] { model.setWords(typed) }
        model.setTextAnimation(.typewriter, isIn: true)
        XCTAssertEqual(words(model.selectedLayer)?.text, "Bonsoir")
        XCTAssertEqual(model.selectedLayer?.animationIn, .typewriter)
        model.undo()
        XCTAssertEqual(model.project.layers.first?.animationIn, .rise)
        model.undo()
        XCTAssertTrue(model.project.layers.isEmpty)
        XCTAssertFalse(model.canUndo)
        model.redo()
        XCTAssertEqual(words(model.project.layers.first)?.text, "Bonsoir")
    }

    func testTextAddedNearTheEndStillLastsThreeSeconds() throws {
        let (model, _) = try makeModel()
        model.seek(to: 12.5)
        model.addText()
        XCTAssertEqual(model.selectedLayer?.start ?? 0, 10, accuracy: 1e-9)
        XCTAssertEqual(model.selectedLayer?.end ?? 0, 13, accuracy: 1e-9)
    }

    func testTextLeftWithoutWordsLeavesNothingBehind() async throws {
        let (model, deps) = try makeModel()
        let before = model.project
        for leave in [{ model.putDownText() }, { model.undo() }, { model.toolTapped(.look) }, { model.presentExport() }] {
            model.addText()
            leave()
            XCTAssertNil(model.selectedLayer)
            XCTAssertEqual(model.project, before)
            XCTAssertFalse(model.canUndo)
        }
        // Not even while it is still open.
        model.addText()
        XCTAssertTrue(model.makeExportModel().project.layers.isEmpty)
        model.keep(withPoster: false)
        await model.draftIsWritten()
        let draft = try await deps.videoDrafts.load(id: model.project.id)
        XCTAssertTrue(draft.project.layers.isEmpty)
    }

    func testTextWhoseWordsAreDeletedGoesAndComesBackWithUndo() throws {
        let (model, _) = try makeModel()
        model.addText()
        model.setWords("Merhaba")
        model.putDownText()
        let id = try XCTUnwrap(model.project.layers.first?.id)
        model.selectText(id)
        model.setWords("")
        model.putDownText()
        XCTAssertTrue(model.project.layers.isEmpty)
        model.undo()
        XCTAssertEqual(words(model.project.layers.first)?.text, "Merhaba")
    }

    func testPlacingAndStylingTextSurvivesSavingAndReopening() async throws {
        let (model, deps) = try makeModel()
        model.addText()
        model.setWords("Merhaba")
        model.beginInteraction()
        for _ in 0..<10 { model.placeSelectedText(dx: 0.02, dy: -0.03, zoom: 1.1, rotation: 2) }
        model.endInteraction()
        let placed = try XCTUnwrap(model.selectedLayer?.overlay)
        XCTAssertEqual(placed.center.x, 0.7, accuracy: 1e-9)
        XCTAssertEqual(placed.center.y, 0.2, accuracy: 1e-9)
        XCTAssertEqual(placed.scale, pow(1.1, 10), accuracy: 1e-9)
        XCTAssertEqual(placed.rotationDegrees, 20, accuracy: 1e-9)
        model.restyleText { $0.colorHex = "#C9A86A"; $0.style = .outline; $0.fontID = "montserrat"; $0.text = "not this" }
        XCTAssertEqual(words(model.selectedLayer)?.text, "Merhaba")
        model.close()
        await model.draftIsWritten()
        let again = VideoEditorViewModel(draft: try await deps.videoDrafts.load(id: model.project.id), deps: deps, entitlement: { .free }, buildsPreview: false)
        XCTAssertEqual(again.project.layers, model.project.layers)
        // The styling, the whole drag and the words are a step each.
        model.undo()
        XCTAssertEqual(words(model.project.layers.first)?.style, TextOverlay(text: "").style)
        model.undo()
        XCTAssertEqual(model.project.layers.first?.overlay.center, .center)
        XCTAssertEqual(words(model.project.layers.first)?.text, "Merhaba")
    }

    func testTextStaysInThePictureAndWithinItsSizes() throws {
        let (model, _) = try makeModel()
        model.addText()
        model.setWords("Uzak")
        model.placeSelectedText(dx: 5, dy: -5, zoom: 1000, rotation: 0)
        XCTAssertEqual(model.selectedLayer?.overlay.center, NormalizedPoint(x: 1, y: 0))
        XCTAssertEqual(model.selectedLayer?.overlay.scale, VideoEditorViewModel.textScales.upperBound)
    }

    func testTakingUpATextShowsItAndOpensItsTool() throws {
        let (model, _) = try makeModel()
        model.addText()
        model.setWords("Merhaba")
        model.setSelectedLayerBound(atPlayhead: true)
        model.putDownText()
        model.toolTapped(.look)
        model.seek(to: 9)
        let id = try XCTUnwrap(model.project.layers.first?.id)
        model.selectText(id)
        XCTAssertEqual(model.activeTool, .text)
        XCTAssertEqual(model.playhead, 0, accuracy: 1e-9)
        model.removeSelectedLayer()
        XCTAssertTrue(model.project.layers.isEmpty)
        XCTAssertNil(model.selectedLayerID)
    }

    func testATextIsFoundUnderTheFinger() {
        let picture = CGRect(x: 40, y: 10, width: 270, height: 480)
        var overlay = Overlay(content: .text(TextOverlay(text: "a")), center: NormalizedPoint(x: 0.5, y: 0.25))
        func hit(_ x: CGFloat, _ y: CGFloat, at t: Seconds = 1) -> Bool {
            VideoTextStage.text(at: CGPoint(x: x, y: y), layers: [TimedLayer(overlay: overlay, start: 0, end: 3)], playhead: t, picture: picture) { _ in
                CGRect(x: -200, y: -40, width: 400, height: 80)
            } != nil
        }
        // The picture is a quarter of the reference width: the text is 100 by 20, with 12 around it.
        XCTAssertTrue(hit(175, 130))
        XCTAssertTrue(hit(175 + 61, 130))
        XCTAssertFalse(hit(175 + 63, 130))
        XCTAssertFalse(hit(175, 130 + 23))
        XCTAssertFalse(hit(175, 130, at: 3.5))
        overlay.rotationDegrees = 90
        XCTAssertTrue(hit(175, 130 + 61))
        XCTAssertFalse(hit(175 + 61, 130))
    }

    // MARK: Adding clips and exporting

    func testMoreClipsGoAfterTheLastAsOneUndoStep() throws {
        let (model, _) = try makeModel()
        model.addClips([
            PickedMedia(id: "v1", kind: .video, pixelSize: PixelSize(width: 1080, height: 1920), duration: 5),
            PickedMedia(id: "p1", kind: .photo, pixelSize: PixelSize(width: 1000, height: 1250))
        ])
        XCTAssertEqual(model.project.clips.map(\.kind), [.video, .video, .photo, .video, .photo])
        XCTAssertEqual(model.selectedClipIndex, 3)
        XCTAssertEqual(model.playhead, 13, accuracy: 1e-9)
        model.addClips([])
        model.undo()
        XCTAssertEqual(model.project.clips.count, 3)
        XCTAssertFalse(model.canUndo)
    }

    func testTheMostUsedToolsComeFirst() {
        XCTAssertEqual(Array(VideoTool.allCases.prefix(5)), [.trim, .split, .text, .music, .look])
        XCTAssertEqual(VideoTool.allCases.count, 12)
    }

    func testTheRailShowsHalfAToolWhenThereAreMore() {
        for width in stride(from: CGFloat(320), through: 700, by: 11) {
            let item = RailMetrics.itemWidth(in: width, count: 12)
            XCTAssertGreaterThanOrEqual(item, 64)
            XCTAssertEqual((width / item).truncatingRemainder(dividingBy: 1), 0.5, accuracy: 1e-6)
        }
        XCTAssertEqual(RailMetrics.itemWidth(in: 960, count: 12), 80, accuracy: 1e-9)
    }

    func testIntroShiftsTheClips() throws {
        let (model, _) = try makeModel()
        let preset = BookendPreset(id: "curtain", name: "Curtain", kind: .intro, duration: 1.5, tier: .free)
        model.setIntro(preset)
        XCTAssertEqual(model.project.intro?.presetID, "curtain")
        XCTAssertEqual(model.project.clipStartTimes.first ?? 0, 1.5, accuracy: 1e-9)
        model.setBookendTitle("Summer", intro: true)
        XCTAssertEqual(model.project.intro?.title, "Summer")
        model.setIntro(nil)
        XCTAssertNil(model.project.intro)
    }

    func testEffectsToggle() throws {
        let (model, _) = try makeModel()
        model.toggleEffect(.glitter)
        XCTAssertEqual(model.effect(of: .glitter)?.tier, .member)
        model.setEffectIntensity(0.3)
        XCTAssertEqual(model.effect(of: .glitter)?.intensity ?? 0, 0.3, accuracy: 1e-9)
        model.toggleEffect(.glitter)
        XCTAssertNil(model.effect(of: .glitter))
    }

    func testMemberEffectAsksForMembershipOnlyAtExport() throws {
        let (model, _) = try makeModel()
        model.toggleEffect(.flicker)
        XCTAssertFalse(model.makeExportModel().decision.requiresMembership)
        model.toggleEffect(.vhsTracking)
        let export = model.makeExportModel()
        XCTAssertTrue(export.decision.requiresMembership)
        XCTAssertTrue(export.canExportWithoutPremium)
        export.exportWithoutPremium()
        XCTAssertFalse(export.decision.requiresMembership)
        XCTAssertEqual(export.project.effects.map(\.kind), [.flicker])
        XCTAssertEqual(export.decision.maxPixelSize, ExportGate.freeVideoMaxPixelSize)
    }

    func testMemberBookendIsNamedAtExport() throws {
        let (model, deps) = try makeModel()
        model.setIntro(BookendPreset(id: "spotlight", name: "Spotlight", kind: .intro, duration: 1.5, tier: .member))
        let bookends = [BookendPreset(id: "spotlight", name: "Spotlight", kind: .intro, duration: 1.5, tier: .member)]
        let items = VideoExportViewModel.premiumBookends(in: model.project, bookends: bookends)
        XCTAssertEqual(items.count, 1)
        XCTAssertTrue(items[0].isBookend)
        let stripped = VideoExportViewModel.strippingPremium(from: model.project, catalog: deps.catalog, bookends: bookends)
        XCTAssertNil(stripped.intro)
    }

    func testMembersExportWithoutAsking() throws {
        let (model, _) = try makeModel(entitlement: .member)
        model.toggleEffect(.glitter)
        let decision = model.makeExportModel().decision
        XCTAssertFalse(decision.requiresMembership)
        XCTAssertFalse(decision.watermark)
    }

    func testAStoppedExportSavesNothingAndCanBeTriedAgain() async throws {
        let (model, _) = try makeModel()
        let export = model.makeExportModel()
        export.startExport(toPhotos: true)
        for _ in 0..<1000 where !export.isBusy { await Task.yield() }
        export.cancelExport()
        XCTAssertTrue(export.isCancelling)
        for _ in 0..<500 where export.isBusy { try await Task.sleep(nanoseconds: 10_000_000) }
        XCTAssertEqual(export.phase, .ready)
        XCTAssertTrue(export.wasCancelled)
        XCTAssertFalse(export.isCancelling)
    }

    func testPickedMediaBecomesATimelineInPickingOrder() {
        let picked = [
            PickedMedia(id: "v1", kind: .video, pixelSize: PixelSize(width: 1080, height: 1920), duration: 5),
            PickedMedia(id: "p1", kind: .photo, pixelSize: PixelSize(width: 1000, height: 1250))
        ]
        let project = MediaPickerView.project(from: picked)
        XCTAssertEqual(project.clips.map(\.kind), [.video, .photo])
        XCTAssertEqual(project.clips[0].duration, 5, accuracy: 1e-9)
        XCTAssertEqual(project.aspect, .story)
    }

    func testTemplateBuildsFromPickedMedia() throws {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        let templates = TemplatesViewModel(deps: deps)
        let template = TemplateDefinition(id: "t", name: "T", tagline: "", tier: .free, slots: [TemplateSlot(beats: 4), TemplateSlot(beats: 2, transition: .dissolve(duration: 0.25))], bpm: 120)
        let picked = [PickedMedia(id: "p1", kind: .photo, pixelSize: PixelSize(width: 10, height: 10))]
        let project = try XCTUnwrap(templates.build(template, media: picked))
        XCTAssertEqual(project.clips.count, 2)
        XCTAssertEqual(project.templateID, "t")
        XCTAssertNil(templates.build(template, media: []))
        XCTAssertNotNil(templates.failure)
    }
}

@MainActor
final class RetouchToolTests: XCTestCase {
    func testRetouchIsOneOperationAndAMemberItem() throws {
        let deps = AppDependencies.sample(catalog: try StudioViewModelTests.catalog())
        let doc = EditDocument(source: SourceAsset(localIdentifier: "sample-0", pixelSize: PixelSize(width: 80, height: 60)))
        let model = StudioViewModel(document: doc, isNew: false, deps: deps, entitlement: { .free })
        model.setRetouch(.smoothing, 0.5)
        model.setRetouch(.jaw, -0.3)
        XCTAssertEqual(model.retouchValue(.smoothing), 0.5, accuracy: 1e-9)
        XCTAssertEqual(model.retouchValue(.jaw), -0.3, accuracy: 1e-9)
        XCTAssertEqual(model.document.operations.filter { if case .retouch = $0.kind { return true } else { return false } }.count, 1)
        XCTAssertTrue(model.makeExportModel().premiumItems.contains(.retouch))
        model.resetRetouch()
        XCTAssertTrue(model.retouch.isNeutral)
        model.applyNaturalRetouch()
        XCTAssertEqual(model.retouch.global, .natural)
        XCTAssertTrue(StudioTool.retouch.isPremium)
    }
}
