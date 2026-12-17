# For a Homebrew tap. It builds on your Mac, so no downloaded app is involved
# and Gatekeeper has nothing to object to.
#
# Before publishing, replace OWNER and fill in sha256 for the release:
#   curl -L <url> | shasum -a 256
class Pith < Formula
  desc "Small, fast, native text editor"
  homepage "https://github.com/OWNER/pith"
  url "https://github.com/OWNER/pith/archive/refs/tags/v0.1.0.tar.gz"
  sha256 "0000000000000000000000000000000000000000000000000000000000000000"
  license "BSD-3-Clause"

  depends_on macos: :sonoma

  def install
    system "Scripts/bundle.sh", "--native"
    prefix.install "dist/Pith.app"
  end

  def caveats
    <<~EOS
      To add Pith to your Applications folder:
        ln -sf #{opt_prefix}/Pith.app /Applications/Pith.app
    EOS
  end

  test do
    assert_path_exists prefix/"Pith.app/Contents/MacOS/Pith"
    system "codesign", "--verify", "--strict", prefix/"Pith.app"
  end
end
