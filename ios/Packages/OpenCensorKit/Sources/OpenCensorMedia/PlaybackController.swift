import AVFoundation
import CoreImage
import Foundation
import Observation
import OpenCensorCore
import OpenCensorRendering
import os

/// Coordinates hardware `AVPlayer` playback, live GPU censor preview, and coalesced frame-accurate scrubbing.
@MainActor
@Observable
public final class PlaybackController {
    public private(set) var isPlaying = false
    public private(set) var positionMs: Int64 = 0
    public private(set) var durationMs: Int64 = 0
    public private(set) var frameRate: Float = 30
    public private(set) var displaySize: CGSize = CGSize(width: 1280, height: 720)

    public let player = AVPlayer()

    private let pipeline: CensorRenderPipeline
    private let tracksLock = OSAllocatedUnfairLock<[PersonTrack]>(initialState: [])
    private var timeObserverToken: Any?
    private var endObserverToken: NSObjectProtocol?
    private var isSeeking = false
    private var pendingSeekMs: Int64?

    public init(pipeline: CensorRenderPipeline = CensorRenderPipeline()) {
        self.pipeline = pipeline
        observeTimeAndPlaybackEnd()
    }

    public func updateTracks(_ tracks: [PersonTrack]) {
        tracksLock.withLock { $0 = tracks }
        // Refresh composition cleanly on paused frames so style/keyframe edits reflect immediately.
        if !isPlaying, let item = player.currentItem, let comp = item.videoComposition {
            item.videoComposition = comp
        }
    }

    public func load(asset: AVAsset) async throws {
        pause()
        let videoTracks = try await asset.loadTracks(withMediaType: .video)
        let duration = try await asset.load(.duration)
        durationMs = max(0, Int64((duration.seconds * 1000).rounded()))
        positionMs = 0

        if let videoTrack = videoTracks.first {
            let (naturalSize, preferredTransform, nominalFps) = try await (
                videoTrack.load(.naturalSize),
                videoTrack.load(.preferredTransform),
                videoTrack.load(.nominalFrameRate)
            )
            let transformed = naturalSize.applying(preferredTransform)
            displaySize = CGSize(width: max(1, abs(transformed.width)), height: max(1, abs(transformed.height)))
            frameRate = nominalFps > 1 ? nominalFps : 30
        }

        let playerItem = AVPlayerItem(asset: asset)
        let lock = tracksLock
        let renderPipeline = pipeline
        let composition = try await AVMutableVideoComposition.videoComposition(
            with: asset,
            applyingCIFiltersWithHandler: { request in
                let tsMs = max(0, Int64((request.compositionTime.seconds * 1000).rounded()))
                let activeTracks = lock.withLock { $0 }
                let rendered = renderPipeline.render(frame: request.sourceImage, at: tsMs, tracks: activeTracks)
                request.finish(with: rendered, context: renderPipeline.context)
            }
        )
        playerItem.videoComposition = composition
        player.replaceCurrentItem(with: playerItem)
    }

    public func togglePlayPause() {
        if isPlaying {
            pause()
        } else {
            play()
        }
    }

    public func play() {
        guard player.currentItem != nil else { return }
        if durationMs > 0, positionMs >= durationMs - 40 {
            seek(toMs: 0)
        }
        player.play()
        isPlaying = true
    }

    public func pause() {
        player.pause()
        isPlaying = false
    }

    public func stepFrames(_ deltaFrames: Int) {
        pause()
        let frameMs = Int64((1000.0 / max(1, frameRate)).rounded())
        let target = min(max(0, positionMs + Int64(deltaFrames) * frameMs), durationMs)
        seek(toMs: target)
    }

    /// Coalesced frame-accurate seek: only one `player.seek` runs at a time while newer scrub targets queue.
    public func seek(toMs targetMs: Int64) {
        let clamped = min(max(0, targetMs), max(0, durationMs))
        positionMs = clamped
        if isSeeking {
            pendingSeekMs = clamped
            return
        }
        performSeek(toMs: clamped)
    }

    public func tearDown() {
        pause()
        if let timeObserverToken {
            player.removeTimeObserver(timeObserverToken)
            self.timeObserverToken = nil
        }
        if let endObserverToken {
            NotificationCenter.default.removeObserver(endObserverToken)
            self.endObserverToken = nil
        }
        player.replaceCurrentItem(with: nil)
    }

    private func performSeek(toMs targetMs: Int64) {
        isSeeking = true
        let cmTime = CMTime(value: targetMs, timescale: 1000)
        player.seek(to: cmTime, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isSeeking = false
                if let next = self.pendingSeekMs {
                    self.pendingSeekMs = nil
                    self.performSeek(toMs: next)
                }
            }
        }
    }

    private func observeTimeAndPlaybackEnd() {
        let interval = CMTime(value: 33, timescale: 1000)
        timeObserverToken = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            let currentMs = max(0, Int64((time.seconds * 1000).rounded()))
            Task { @MainActor [weak self] in
                guard let self, !self.isSeeking else { return }
                self.positionMs = min(currentMs, max(0, self.durationMs))
            }
        }

        endObserverToken = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemDidPlayToEndTime,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self else { return }
                self.isPlaying = false
                self.positionMs = self.durationMs
            }
        }
    }
}
