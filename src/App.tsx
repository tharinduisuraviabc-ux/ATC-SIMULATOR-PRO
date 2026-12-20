/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

export default function App() {
  return (
    <main className="w-screen h-dvh overflow-hidden bg-[#040810]">
      <iframe
        src="./game.html"
        title="ATC SIMULATOR PRO — Five-Runway International ATC Simulator"
        className="w-full h-full border-0 block"
        allow="fullscreen; autoplay"
      />
    </main>
  );
}
