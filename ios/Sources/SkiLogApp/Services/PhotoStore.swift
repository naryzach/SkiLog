import Foundation
import SwiftUI
import ImageIO
#if canImport(UIKit)
import UIKit
import Photos
#endif
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Handles saving camera / picked photos, extracting EXIF capture time & GPS, thumbnail caching, and viewer rendering.
public final class PhotoStore: ObservableObject {
    public let photosDirectory: URL
    #if canImport(UIKit)
    private let thumbCache = NSCache<NSString, UIImage>()
    #endif

    public init(photosDirectory: URL) {
        self.photosDirectory = photosDirectory
        try? FileManager.default.createDirectory(at: photosDirectory, withIntermediateDirectories: true)
    }

    public func fileURL(for photo: SkiPhoto) -> URL {
        photosDirectory.appendingPathComponent(photo.fileName)
    }

    /// Reads EXIF timestamp and GPS coordinates from raw image data.
    public static func readExif(from data: Data) -> PhotoExif {
        guard let src = CGImageSourceCreateWithData(data as CFData, nil),
              let props = CGImageSourceCopyPropertiesAtIndex(src, 0, nil) as? [CFString: Any] else {
            return PhotoExif(takenAtMs: nil, modifiedAtMs: nil, location: nil)
        }

        var takenMs: Int64? = nil
        if let exif = props[kCGImagePropertyExifDictionary] as? [CFString: Any],
           let dtStr = exif[kCGImagePropertyExifDateTimeOriginal] as? String {
            let df = DateFormatter()
            df.locale = Locale(identifier: "en_US_POSIX")
            df.dateFormat = "yyyy:MM:dd HH:mm:ss"
            df.timeZone = .current
            if let date = df.date(from: dtStr) {
                let sub = PhotoGeo.subSecondMs(exif[kCGImagePropertyExifSubsecTimeOriginal] as? String)
                takenMs = Int64(date.timeIntervalSince1970 * 1000.0) + sub
            }
        }

        var loc: PhotoLocation? = nil
        if let gps = props[kCGImagePropertyGPSDictionary] as? [CFString: Any],
           var lat = gps[kCGImagePropertyGPSLatitude] as? Double,
           var lon = gps[kCGImagePropertyGPSLongitude] as? Double {
            if (gps[kCGImagePropertyGPSLatitudeRef] as? String) == "S" { lat = -lat }
            if (gps[kCGImagePropertyGPSLongitudeRef] as? String) == "W" { lon = -lon }
            var alt = gps[kCGImagePropertyGPSAltitude] as? Double
            if let a = alt, (gps[kCGImagePropertyGPSAltitudeRef] as? Int) == 1 { alt = -a }
            let candidate = PhotoLocation(lat: lat, lon: lon, alt: alt)
            if candidate.isValid { loc = candidate }
        }

        return PhotoExif(takenAtMs: takenMs, modifiedAtMs: nil, location: loc)
    }

    #if canImport(UIKit)
    /// Saves a JPEG image into SkiLog's photo store, optionally mirrors it to the user's Apple Photos library,
    /// resolves its GPS coordinates from the live track or EXIF, and returns the `SkiPhoto` pin.
    public func pinImage(
        _ image: UIImage,
        rawData: Data? = nil,
        sessionId: String,
        launchedAtMs: Int64,
        track: Track?,
        lastFix: PhotoLocation?
    ) -> SkiPhoto? {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000.0)
        let jpegData = rawData ?? image.jpegData(compressionQuality: 0.88)
        guard let data = jpegData else { return nil }

        let exif = Self.readExif(from: data)
        let takenAt = PhotoGeo.captureTime(exifTimeMs: exif.takenAtMs, modifiedAtMs: exif.modifiedAtMs, launchedAtMs: launchedAtMs, nowMs: nowMs)
        guard let loc = PhotoGeo.resolve(track: track, takenAtMs: takenAt, exif: exif.location, lastFix: lastFix) else {
            return nil
        }

        let fileName = "ski_\(takenAt)_\(UUID().uuidString.prefix(6)).jpg"
        let dest = photosDirectory.appendingPathComponent(fileName)
        do {
            try data.write(to: dest, options: .atomic)
        } catch {
            return nil
        }

        // Best-effort save to Apple Photos library when authorized
        let auth = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        if auth == .authorized || auth == .limited {
            PHPhotoLibrary.shared().performChanges({
                PHAssetChangeRequest.creationRequestForAsset(from: image)
            }, completionHandler: nil)
        }

        return SkiPhoto(
            sessionId: sessionId,
            fileName: fileName,
            takenAtMs: takenAt,
            lat: loc.lat,
            lon: loc.lon,
            alt: loc.alt,
            caption: ""
        )
    }

    public func thumbnail(for photo: SkiPhoto, maxPixel: CGFloat = 180) -> UIImage? {
        let key = "\(photo.fileName)-\(Int(maxPixel))" as NSString
        if let cached = thumbCache.object(forKey: key) { return cached }
        let url = fileURL(for: photo)
        guard let src = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        let opts: [CFString: Any] = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceThumbnailMaxPixelSize: maxPixel,
            kCGImageSourceCreateThumbnailWithTransform: true
        ]
        guard let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, opts as CFDictionary) else { return nil }
        let img = UIImage(cgImage: cg)
        thumbCache.setObject(img, forKey: key)
        return img
    }

    public func fullImage(for photo: SkiPhoto) -> UIImage? {
        let url = fileURL(for: photo)
        guard let data = try? Data(contentsOf: url) else { return nil }
        return UIImage(data: data)
    }
    #endif
}

// MARK: - Camera & Photo Library UIKit Bridges

#if canImport(UIKit)
public struct CameraCaptureSheet: UIViewControllerRepresentable {
    public let onImage: (UIImage) -> Void
    public let onCancel: () -> Void

    public init(onImage: @escaping (UIImage) -> Void, onCancel: @escaping () -> Void) {
        self.onImage = onImage
        self.onCancel = onCancel
    }

    public func makeCoordinator() -> Coordinator { Coordinator(parent: self) }

    public func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = UIImagePickerController.isSourceTypeAvailable(.camera) ? .camera : .photoLibrary
        picker.delegate = context.coordinator
        return picker
    }

    public func updateUIViewController(_ uiViewController: UIImagePickerController, context: Context) {}

    public final class Coordinator: NSObject, UINavigationControllerDelegate, UIImagePickerControllerDelegate {
        let parent: CameraCaptureSheet
        init(parent: CameraCaptureSheet) { self.parent = parent }

        public func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let img = info[.originalImage] as? UIImage {
                parent.onImage(img)
            } else {
                parent.onCancel()
            }
        }

        public func imagePickerControllerDidCancel(_ picker: UIImagePickerController) {
            parent.onCancel()
        }
    }
}
#endif

// MARK: - PhotoStrip & PhotoViewerSheet

public struct PhotoStripView: View {
    @Environment(\.skiPalette) private var p
    let photos: [SkiPhoto]
    let photoStore: PhotoStore
    let timeZone: TimeZone
    let onSelect: (SkiPhoto) -> Void

    public init(photos: [SkiPhoto], photoStore: PhotoStore, timeZone: TimeZone = .current, onSelect: @escaping (SkiPhoto) -> Void) {
        self.photos = photos
        self.photoStore = photoStore
        self.timeZone = timeZone
        self.onSelect = onSelect
    }

    public var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                ForEach(photos) { photo in
                    Button { onSelect(photo) } label: {
                        ZStack(alignment: .bottom) {
                            #if canImport(UIKit)
                            if let thumb = photoStore.thumbnail(for: photo, maxPixel: 240) {
                                Image(uiImage: thumb)
                                    .resizable()
                                    .scaledToFill()
                                    .frame(width: 92, height: 92)
                                    .clipped()
                            } else {
                                placeholder
                            }
                            #else
                            placeholder
                            #endif

                            Text(Fmt.time(photo.takenAtMs, timeZone: timeZone))
                                .font(.system(size: 10, weight: .medium))
                                .foregroundColor(.white)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 3)
                                .background(Color.black.opacity(0.55))
                        }
                        .frame(width: 92, height: 92)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private var placeholder: some View {
        ZStack {
            p.surfaceContainerHigh
            Image(systemName: "camera.fill").foregroundColor(p.onSurfaceVariant)
        }
        .frame(width: 92, height: 92)
    }
}

public struct PhotoViewerSheet: View {
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let photo: SkiPhoto
    let photoStore: PhotoStore
    let units: UnitSystem
    let timeZone: TimeZone
    let onUpdateCaption: ((String) -> Void)?
    let onRemove: (() -> Void)?

    @State private var scale: CGFloat = 1.0
    @State private var editingCaption = false
    @State private var draftCaption = ""
    @State private var confirmRemove = false

    public init(
        photo: SkiPhoto,
        photoStore: PhotoStore,
        units: UnitSystem,
        timeZone: TimeZone = .current,
        onUpdateCaption: ((String) -> Void)? = nil,
        onRemove: (() -> Void)? = nil
    ) {
        self.photo = photo
        self.photoStore = photoStore
        self.units = units
        self.timeZone = timeZone
        self.onUpdateCaption = onUpdateCaption
        self.onRemove = onRemove
    }

    public var body: some View {
        NavigationStack {
            VStack(spacing: 14) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(Fmt.time(photo.takenAtMs, timeZone: timeZone))
                        .font(.system(size: 18, weight: .bold))
                        .foregroundColor(p.onSurface)
                    let altPart = photo.alt.map { "Altitude \(Units.height(m: $0, system: units)) · " } ?? ""
                    Text("\(altPart)\(String(format: "%.4f, %.4f", photo.lat, photo.lon))")
                        .font(.system(size: 12).monospacedDigit())
                        .foregroundColor(p.onSurfaceVariant)
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                ZStack {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(p.surfaceContainerHigh)
                    #if canImport(UIKit)
                    if let img = photoStore.fullImage(for: photo) {
                        Image(uiImage: img)
                            .resizable()
                            .scaledToFit()
                            .scaleEffect(scale)
                            .gesture(
                                MagnificationGesture()
                                    .onChanged { val in scale = max(1.0, min(4.0, val)) }
                                    .onEnded { _ in if scale < 1.05 { withAnimation { scale = 1.0 } } }
                            )
                            .onTapGesture(count: 2) {
                                withAnimation { scale = scale > 1.1 ? 1.0 : 2.2 }
                            }
                    } else {
                        missingPlaceholder
                    }
                    #else
                    missingPlaceholder
                    #endif
                }
                .frame(maxHeight: 380)
                .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))

                if !photo.caption.isEmpty {
                    Text(photo.caption)
                        .font(.system(size: 15))
                        .foregroundColor(p.onSurface)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .onTapGesture {
                            if onUpdateCaption != nil {
                                draftCaption = photo.caption
                                editingCaption = true
                            }
                        }
                } else if onUpdateCaption != nil {
                    Button("Add caption") {
                        draftCaption = photo.caption
                        editingCaption = true
                    }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(p.primary)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }

                HStack(spacing: 10) {
                    if onUpdateCaption != nil {
                        Button {
                            draftCaption = photo.caption
                            editingCaption = true
                        } label: {
                            Label(photo.caption.isEmpty ? "Add caption" : "Edit caption", systemImage: "pencil")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.bordered)
                    }
                    if onRemove != nil {
                        Button(role: .destructive) {
                            confirmRemove = true
                        } label: {
                            Label("Remove pin", systemImage: "trash")
                        }
                        .buttonStyle(.bordered)
                    }
                }

                Spacer()
            }
            .padding(16)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("Photo")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .alert("Photo caption", isPresented: $editingCaption) {
                TextField("Caption", text: $draftCaption)
                Button("Save") { onUpdateCaption?(draftCaption) }
                Button("Cancel", role: .cancel) {}
            }
            .alert("Remove photo pin?", isPresented: $confirmRemove) {
                Button("Remove", role: .destructive) {
                    onRemove?()
                    dismiss()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("This removes the marker from this ski day. The picture itself stays in your Photos library.")
            }
        }
    }

    private var missingPlaceholder: some View {
        VStack(spacing: 8) {
            Image(systemName: "photo")
                .font(.system(size: 36))
                .foregroundColor(p.outline)
            Text("SkiLog can't open this picture any more.")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
        }
        .padding(24)
    }
}
