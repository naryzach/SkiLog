import XCTest

/// Goes through the app like a person would, and saves a picture of every screen.
/// The tests run in the order of their names on a new simulator, and each one goes on with the data of the one before.
final class ScreensTest: XCTestCase {
    private let app = XCUIApplication()
    private var isReporting = false

    override func setUp() {
        continueAfterFailure = false
        XCUIDevice.shared.orientation = .portrait
        app.launch()
    }

    override func tearDown() { XCUIDevice.shared.orientation = .portrait }

    /// Leaves the reason and what was on the screen next to the pictures. The build prints it.
    override func record(_ issue: XCTIssue) {
        // SwiftUI says this about its own bar above the keyboard, which has no size yet when it comes up.
        // It is left out before the app is asked for anything, because asking can bring up the next message.
        if issue.compactDescription.contains("Invalid frame dimension") { return }
        let folder = ProcessInfo.processInfo.environment["SCREENS"]
        if let folder, isReporting {
            // Something went wrong while the reason was being written down. Without this, nobody would know what.
            let file = URL(fileURLWithPath: folder).appendingPathComponent("problem-\(name.suffix(14).filter(\.isLetter))-\(ProcessInfo.processInfo.processIdentifier).txt")
            try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
            try? Data("\(name), while reporting: \(issue.compactDescription)\n".utf8).write(to: file)
        }
        if let folder, !isReporting {
            isReporting = true
            defer { isReporting = false }
            let width = Int(min(app.frame.width, app.frame.height))
            let line = issue.sourceCodeContext.location?.lineNumber ?? 0
            let report = "\(name) on \(width), line \(line): \(issue.compactDescription)\n\(app.debugDescription)\n"
            try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
            try? Data(report.utf8).write(to: URL(fileURLWithPath: folder).appendingPathComponent("problem-\(width)-\(line).txt"))
        }
        super.record(issue)
    }

    // MARK: - Helpers

    private func picture(_ name: String, after seconds: Double = 0.7) {
        Thread.sleep(forTimeInterval: seconds)
        guard let folder = ProcessInfo.processInfo.environment["SCREENS"] else { return }
        let size = app.frame.size
        let file = "\(Int(min(size.width, size.height)))-\(name).jpg"
        try? FileManager.default.createDirectory(atPath: folder, withIntermediateDirectories: true)
        try? XCUIScreen.main.screenshot().image.jpegData(compressionQuality: 0.7)?
            .write(to: URL(fileURLWithPath: folder).appendingPathComponent(file))
    }

    private func button(_ name: String) -> XCUIElement { app.buttons[name].firstMatch }

    /// The first button whose name starts like this.
    private func button(startingWith start: String) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", start)).firstMatch
    }

    /// The first row in Days. It starts with its date, such as "26, DEC", so it is found on any day.
    private var newestDay: XCUIElement {
        app.buttons.matching(NSPredicate(format: "label MATCHES %@", "[0-9]{1,2}, [A-Z]{3}, .*")).firstMatch
    }

    private func tap(_ name: String, scroll: Bool = false, line: UInt = #line) {
        tap(button(name), name, scroll: scroll, line: line)
    }

    /// Scrolls down to the element first, when asked to.
    private func tap(_ element: XCUIElement, _ name: String, scroll: Bool = false, line: UInt = #line) {
        if scroll {
            for _ in 0..<12 where !(element.exists && element.isHittable) { app.swipeUp(velocity: .slow) }
            // Half under the tab bar it counts as reachable, but the tap would go to the bar.
            if element.exists, element.frame.maxY > app.frame.height - 110 { app.swipeUp(velocity: .slow) }
        }
        guard element.waitForExistence(timeout: 5) else {
            picture("99-missing-\(line)")
            return XCTFail("There is no \(name)", line: line)
        }
        element.tap()
    }

    /// Types into a field, in place of what is there.
    private func type(_ text: String, into label: String, line: UInt = #line) {
        let field = app.descendants(matching: .any).matching(NSPredicate(format: "label == %@ AND (elementType == %d OR elementType == %d OR elementType == %d)", label,
            XCUIElement.ElementType.textField.rawValue, XCUIElement.ElementType.textView.rawValue, XCUIElement.ElementType.searchField.rawValue)).firstMatch
        tap(field, "field \(label)", line: line)
        if let old = field.value as? String, !old.isEmpty, old != field.placeholderValue {
            field.typeText(String(repeating: XCUIKeyboardKey.delete.rawValue, count: old.count))
        }
        field.typeText(text)
    }

    private func text(_ part: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", part)).firstMatch
    }

    private func see(_ part: String, line: UInt = #line) {
        guard !text(part).waitForExistence(timeout: 5) else { return }
        picture("99-missing-\(line)")
        XCTFail("\(part) is not on the screen", line: line)
    }

    /// Taps a button of a question. A tap while the question is still coming up can get lost, so it is asked for again.
    private func answer(_ name: String, line: UInt = #line) {
        let choice = app.alerts.buttons[name].firstMatch
        guard choice.waitForExistence(timeout: 5) else { return XCTFail("There is no question with \(name)", line: line) }
        Thread.sleep(forTimeInterval: 0.5)
        choice.tap()
        if !app.alerts.firstMatch.waitForNonExistence(timeout: 2), choice.exists { choice.tap() }
    }

    private func back() { app.navigationBars.buttons.element(boundBy: 0).tap() }

    // MARK: - Tests

    func testA_Recording() {
        picture("01-home", after: 1.5)
        tap("Days")
        picture("02-days-empty")
        tap("Stats")
        picture("03-stats-empty")
        tap("Mountains")
        picture("04-mountains-empty")
        tap("Ski")

        tap("Run with simulated mountain GPS")
        see("Last run")
        picture("05-live", after: 1.5)
        tap(button(startingWith: "Last run"), "Last run")
        see("Today's runs")
        picture("06-runs")
        tap("All")
        tap(button(startingWith: "9, Run 9"), "Run 9", scroll: true)
        see("Vertical drop")
        picture("07-run", after: 2)
        tap("Done")

        tap(button(startingWith: "Take a photo"), "camera")
        let photo = app.images.matching(NSPredicate(format: "label BEGINSWITH 'Photo'")).firstMatch
        if photo.waitForExistence(timeout: 8) {
            picture("08-pick-photo")
            photo.tap()
            XCTAssertTrue(button("Take a photo, 1 so far").waitForExistence(timeout: 8))
            // The choice of photos is still going down, and takes every tap until then.
            Thread.sleep(forTimeInterval: 1.5)
        } else {
            picture("08-no-photos")
            tap("Cancel")
            Thread.sleep(forTimeInterval: 1.5)
        }

        tap("Pause")
        see("Paused")
        picture("09-paused")
        tap("Resume")
        tap(button(startingWith: "Fast lap"), "Fast lap")
        picture("10-lap-ready")
        tap("Start now")
        picture("11-lap", after: 4)
        tap("End lap")
        see("Lap saved")
        picture("12-lap-saved", after: 1.5)
        tap("Close")

        // iOS may close the app at any time. The day must not be lost.
        XCUIDevice.shared.press(.home)
        Thread.sleep(forTimeInterval: 2)
        app.terminate()
        app.launch()
        see("Your last day was interrupted")
        picture("13-interrupted")
        tap("Carry on recording")
        tap("Stop")
        picture("14-finish")
        answer("Finish and save")
        see("Recent days")
        picture("15-home-with-day", after: 1.5)
    }

    func testB_Day() {
        tap("Days")
        picture("20-days")
        tap(newestDay, "the day")
        see("Runs")
        picture("21-day", after: 2)
        app.swipeUp()
        picture("22-day-map", after: 2)
        app.swipeUp()
        picture("23-day-chart")
        app.swipeUp()
        picture("24-day-runs")
        tap("More")
        tap("Edit notes & rating")
        type("Fresh snow, few people", into: "Notes")
        picture("25-edit")
        tap("Save")
        tap("More")
        tap("Change mountain")
        picture("26-choose-mountain")
        let search = app.searchFields.firstMatch
        tap(search, "search")
        // The first letters get lost while the keyboard is still coming up.
        _ = app.keyboards.firstMatch.waitForExistence(timeout: 5)
        Thread.sleep(forTimeInterval: 0.7)
        search.typeText("Verbier")
        picture("27-search")
        tap(button(startingWith: "Verbier"), "Verbier")
        XCTAssertTrue(app.navigationBars.staticTexts.matching(NSPredicate(format: "label CONTAINS 'Verbier'")).firstMatch.waitForExistence(timeout: 5))
        for _ in 0..<8 where !button(startingWith: "1, Lap 1").isHittable { app.swipeUp() }
        tap(button(startingWith: "·, Lap 1"), "Lap 1", scroll: true)
        see("First lap on this course")
        picture("28-lap", after: 2)
        app.swipeUp()
        picture("29-lap-2")
        app.swipeUp()
        picture("30-lap-3")
    }

    func testC_Totals() {
        tap("Stats")
        picture("40-stats", after: 1.5)
        app.swipeUp()
        picture("41-stats-2")
        app.swipeUp()
        picture("42-stats-3")
        tap("Mountains")
        picture("43-mountains")
        tap(button(startingWith: "Verbier"), "Verbier")
        picture("44-mountain", after: 2)
        app.swipeUp()
        picture("45-mountain-2", after: 2)
    }

    func testD_Settings() {
        tap("Settings")
        picture("50-settings")
        app.swipeUp()
        picture("51-settings-2")
        tap(button(startingWith: "Days goal"), "Days goal", scroll: true)
        let goal = app.alerts.textFields.firstMatch
        tap(goal, "goal")
        goal.typeText("99999999999999999999")
        answer("Save")
        tap(button(startingWith: "Vertical goal"), "Vertical goal")
        tap(goal, "goal")
        goal.typeText("99999999999999999999")
        picture("52-goal")
        answer("Save")
        picture("53-settings-goals")
        tap(button(startingWith: "Backup"), "Backup", scroll: true)
        picture("54-backup")
        tap(button(startingWith: "NAS"), "NAS", scroll: true)
        type("http://127.0.0.1:9", into: "Server address")
        see("isn't encrypted")
        type("https://127.0.0.1:9", into: "Server address")
        type("somebody", into: "Username")
        picture("55-backup-server")
        tap("Test connection & save", scroll: true)
        Thread.sleep(forTimeInterval: 3)
        app.swipeDown()
        app.swipeDown()
        picture("56-backup-problem")
        back()
        tap(button(startingWith: "Import & export"), "Import & export", scroll: true)
        picture("57-data")
        tap(button(startingWith: "Full backup"), "Full backup")
        picture("58-share", after: 3)
        app.terminate()
        app.launch()
        picture("59-home-goals", after: 1.5)
    }

    func testE_DarkAndMap() {
        tap("Settings")
        tap(button(startingWith: "Theme"), "Theme", scroll: true)
        tap("Dark")
        picture("60-dark-settings")
        back()
        picture("61-dark-home")
        tap("Trail map")
        picture("62-dark-map", after: 5)
        tap("Map style Satellite")
        picture("63-dark-satellite", after: 4)
        back()
        tap("Days")
        tap(newestDay, "the day")
        app.swipeUp()
        picture("64-dark-day", after: 2)
    }

    func testF_Landscape() {
        tap("Run with simulated mountain GPS")
        see("Last run")
        XCUIDevice.shared.orientation = .landscapeLeft
        picture("70-landscape-live", after: 2)
        tap("Stop", scroll: true)
        picture("71-landscape-finish")
        answer("Finish and save")
        see("season")
        picture("72-landscape-home", after: 1.5)
    }
}
