# Sound candidates (debug builds only)

Candidates for the sounds of ADR-0034, to choose on the components page. Every file comes from Kenney
(www.kenney.nl), license CC0 1.0 (https://creativecommons.org/publicdomain/zero/1.0/):

- every file not named `jingles_*`: "Interface Sounds" (https://kenney.nl/assets/interface-sounds)
- `jingles_*`: "Music Jingles" (https://kenney.nl/assets/music-jingles)

Converted to OGG Vorbis, mono, 44.1 kHz, leading silence removed, normalized to about -16 LUFS with peaks
under -1 dBTP. The chosen files move to `res/raw` and the credits file; these are removed then.
