import SwiftUI

enum ViimColors {
    // Palette « Harmattan » : chaleureuse, lisible en plein soleil, originale.
    static let sandBackground = Color(hex: 0xFBF7F0)
    static let cardWarm = Color.white
    static let borderWarm = Color(hex: 0xEDE5D8)
    static let inkNight = Color(hex: 0x16202A)
    static let slateMuted = Color(hex: 0x55606B)
    static let indigoPagne = Color(hex: 0x2F3A8F)
    static let laterite = Color(hex: 0xD9622B)
    static let soleilFaso = Color(hex: 0xF5B700)
    static let soleilText = Color(hex: 0x8A5A00)
    static let vertNere = Color(hex: 0x1F7A5A)
    static let dangerRed = Color(hex: 0xC62828)
    static let sponsoredSand = Color(hex: 0xF1ECE3)

    // Alias historiques mappés sur Harmattan pour cohérence sur toute l'app.
    static let navy = indigoPagne
    static let blue = indigoPagne
    static let red = dangerRed
    static let green = vertNere
    static let gold = laterite
    static let success = vertNere
    static let warning = Color(hex: 0xF29B1D)
    static let warningText = Color(hex: 0x9A5B00)
    static let danger = dangerRed
    static let background = sandBackground
    static let border = borderWarm
    static let text = inkNight
    static let muted = slateMuted
}

extension Color {
    init(hex: UInt, opacity: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255,
            green: Double((hex >> 8) & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255,
            opacity: opacity
        )
    }
}
