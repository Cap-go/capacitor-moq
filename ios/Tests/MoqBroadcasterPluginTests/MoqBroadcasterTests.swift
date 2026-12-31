import XCTest
@testable import MoqBroadcasterPlugin

class MoqBroadcasterTests: XCTestCase {
    func testPluginVersion() {
        XCTAssertEqual(MoqBroadcasterPlugin.pluginVersion, "9.0.0")
    }

    func testIdleStatus() async {
        let engine = MoqBroadcasterEngine(onStatus: { _ in }, onError: { _, _ in })
        let status = await engine.status()
        XCTAssertEqual(status["state"] as? String, "idle")
        XCTAssertEqual(status["muted"] as? Bool, false)
    }
}
