import {
	Captions,
	CirclePause,
	CircleStop,
	Clapperboard,
	EllipsisVertical,
	Maximize,
	Mic,
	Pause,
	Play,
	RotateCcw,
	Search,
	SkipBack,
	SkipForward,
	Trash2,
} from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";

const duration = 12;
const timecode = (time: number) =>
	`0:${String(Math.floor(time)).padStart(2, "0")}`;
const clamp = (n: number) => Math.max(0, Math.min(1, n));

function spring(seconds: number) {
	const decay = 42.2 / (2 * 1.5);
	const frequency = Math.sqrt(decay ** 2 - 286 / 1.5);
	const t = Math.max(0, seconds);
	if (t >= 0.62) return 1;
	return (
		1 -
		Math.exp(-decay * t) *
			(Math.cosh(frequency * t) +
				(decay / frequency) * Math.sinh(frequency * t))
	);
}

function usePlayer(initialTime: number) {
	const [time, setTime] = useState(initialTime);
	const [playing, setPlaying] = useState(false);
	const [speed, setSpeed] = useState(1);
	const [reduced, setReduced] = useState(false);
	useEffect(() => {
		const media = matchMedia("(prefers-reduced-motion: reduce)");
		const update = () => setReduced(media.matches);
		update();
		media.addEventListener("change", update);
		return () => media.removeEventListener("change", update);
	}, []);
	useEffect(() => {
		if (!playing) return;
		let last = performance.now();
		let frame = requestAnimationFrame(tick);
		function tick(now: number) {
			const elapsed = Math.max(0, now - last) / 1000;
			last = now;
			setTime((current) => Math.min(duration, current + elapsed * speed));
			frame = requestAnimationFrame(tick);
		}
		return () => cancelAnimationFrame(frame);
	}, [playing, speed]);
	useEffect(() => {
		if (time === duration) setPlaying(false);
	}, [time]);

	function seek(seconds: number) {
		setPlaying(false);
		setTime(seconds);
	}
	function toggle() {
		if (time === duration) setTime(0);
		setPlaying(!playing);
	}
	return { time, playing, speed, setSpeed, reduced, seek, toggle };
}

type Player = ReturnType<typeof usePlayer>;

function Flower({ x, y, size }: { x: number; y: number; size: number }) {
	return (
		<image
			href="/landing/Bloom.svg"
			x={x - size / 2}
			y={y - size / 2}
			width={size}
			height={size}
		/>
	);
}

function Pointer({
	x,
	y,
	scale = 1,
}: {
	x: number;
	y: number;
	scale?: number;
}) {
	return (
		<path
			transform={`translate(${x} ${y}) scale(${scale})`}
			d="M-1 -2 6 28 12 17 24 17Z"
			stroke="white"
			strokeLinejoin="round"
			strokeWidth="2.5"
			fill="#0A0C10"
		/>
	);
}

function Artwork({
	player,
	viewer = false,
	annotated = false,
}: {
	player: Player;
	viewer?: boolean;
	annotated?: boolean;
}) {
	const { time, reduced } = player;
	const review = time >= 6;
	const click = review ? 8 : 4;
	const zoom = reduced
		? 1
		: 1 + 0.22 * (spring(time - click) - spring(time - click - 1.35));
	const move = clamp((time - 8.75) / 1.1);
	const offset = 130 * (1 - clamp((time - 1) / 2));
	const x = review ? 392 + 36 * move : 530 + offset;
	const y = review ? 338 : 259;
	const label = review
		? "Bloom on blue, with the B moving clear of the petals"
		: "Bloom selected beside the blue petals";
	return (
		<svg
			className={`art ${review ? "review" : ""}`}
			role="img"
			aria-label={label}
			viewBox={
				viewer
					? review
						? "0 0 824 584"
						: "0 -70 824 584"
					: review
						? "-58 -19 940 584"
						: "0 0 1280 346"
			}
			preserveAspectRatio={
				review && !viewer ? "xMidYMid slice" : "xMidYMid meet"
			}
		>
			<g
				transform={`translate(${x} ${y}) scale(${zoom}) translate(${-x} ${-y})`}
			>
				{review ? (
					<>
						<Flower x={116 - 94 * move} y={322} size={720} />
						<text x={329 + 36 * move} y="333" fontSize="218" fill="white">
							Bloom
						</text>
						{annotated && time === 8 && (
							<circle
								cx="378"
								cy="294"
								r="53"
								fill="none"
								stroke="#ff4766"
								strokeWidth="5"
							/>
						)}
					</>
				) : (
					<>
						<Flower x={895} y={202} size={720} />
						<g transform={`translate(${offset} 0)`}>
							<text x="135" y="233" fontSize="192" fill="currentColor">
								Bloom
							</text>
							<rect
								x="122"
								y="79"
								width="408"
								height="180"
								stroke="var(--selection)"
								strokeWidth="2"
								fill="none"
							/>
							{[79, 259].flatMap((top) =>
								[122, 530].map((left) => (
									<rect
										key={`${top}-${left}`}
										x={left - 4.5}
										y={top - 4.5}
										width="9"
										height="9"
										stroke="var(--selection)"
										strokeWidth="2"
										fill="var(--paper)"
									/>
								)),
							)}
						</g>
					</>
				)}
				<Pointer
					x={x + 90 * clamp((click - time) / 1.5)}
					y={y - 64 * clamp((click - time) / 1.5)}
					scale={review ? 1.25 : 1}
				/>
			</g>
		</svg>
	);
}

function PlayButton({
	player,
	onPlay,
}: {
	player: Player;
	onPlay?: () => void;
}) {
	const Icon = player.playing ? Pause : Play;
	return (
		<button
			type="button"
			className="play"
			aria-label={player.playing ? "Pause recording" : "Play recording"}
			onClick={() => {
				if (!player.playing) onPlay?.();
				player.toggle();
			}}
		>
			<Icon size={16} fill="currentColor" />
		</button>
	);
}

function Scrubber({ player }: { player: Player }) {
	return (
		<input
			className="scrubber"
			type="range"
			aria-label="Recording position"
			min={0}
			max={duration}
			step={0.1}
			value={player.time}
			aria-valuetext={timecode(player.time)}
			onChange={(event) => player.seek(event.currentTarget.valueAsNumber)}
		/>
	);
}

export function Editor({ onPlay }: { onPlay: () => void }) {
	const player = usePlayer(4);
	const [captions, setCaptions] = useState(false);
	const [split, setSplit] = useState<number | null>(null);
	const [scale, setScale] = useState(1);
	const position = `${(player.time / duration) * 100}%`;
	const edits =
		split === null
			? [0, 4, 8, duration]
			: [0, 4, 8, duration, split].sort((a, b) => a - b);
	return (
		<section className="editor" aria-label="Bloom editing demo">
			<div className="preview" style={{ scale }}>
				<Artwork player={player} />
			</div>
			{captions && (
				<span className="caption">
					{player.time < 6
						? "Move the type clear of the petals."
						: "Shift the B to the right."}
				</span>
			)}
			<div className="transport">
				<span>
					{timecode(player.time)} <span className="muted">/ 0:12</span>
				</span>
				<div>
					<button
						type="button"
						aria-label="Previous edit"
						onClick={() =>
							player.seek(edits.findLast((at) => at < player.time) ?? 0)
						}
					>
						<SkipBack size={16} fill="currentColor" />
					</button>
					<PlayButton player={player} onPlay={onPlay} />
					<button
						type="button"
						aria-label="Next edit"
						onClick={() =>
							player.seek(edits.find((at) => at > player.time) ?? duration)
						}
					>
						<SkipForward size={16} fill="currentColor" />
					</button>
				</div>
				<div className="tools">
					<button
						type="button"
						disabled={
							split === null && (player.time === 0 || player.time === duration)
						}
						onClick={() => setSplit(split === null ? player.time : null)}
					>
						{split === null ? "Split" : "Join"}
					</button>
					<input
						type="range"
						min={1}
						max={1.6}
						step={0.01}
						value={scale}
						aria-label="Preview magnification"
						onChange={(event) => setScale(event.currentTarget.valueAsNumber)}
					/>
					<button
						type="button"
						aria-label="Enlarge preview"
						disabled={scale >= 1.6}
						onClick={() => setScale(Math.min(1.6, scale + 0.1))}
					>
						+
					</button>
				</div>
			</div>
			<div className="timeline">
				<div className="tracks">
					<button
						type="button"
						aria-pressed={captions}
						onClick={() => setCaptions(!captions)}
					>
						<Captions size={15} /> Captions
					</button>
					<span>
						<Clapperboard size={26} /> Video
					</span>
					<span>
						<Search size={26} /> Zoom
					</span>
				</div>
				<div className="sequence">
					<div className="ticks">
						{Array.from({ length: duration + 1 }, (_, i) => (
							<span key={timecode(i)}>{timecode(i)}</span>
						))}
					</div>
					<div className="clip">
						Clip
						{split !== null && (
							<i style={{ left: `${(split / duration) * 100}%` }} />
						)}
					</div>
					<div className="zooms">
						<span>Automatic Zoom</span>
						<span>Automatic Zoom</span>
					</div>
					<div className="needle" style={{ left: position }} />
					<Scrubber player={player} />
				</div>
			</div>
		</section>
	);
}

export function Modes() {
	const [edited, setEdited] = useState(true);
	return (
		<section className="wrap modes" id={"modes"}>
			<h2>What happens when you stop?</h2>
			<div className="columns">
				{[false, true].map((studio) => (
					<div key={String(studio)} id={studio ? "studio" : "instant"}>
						<button
							type="button"
							className={`comparison ${studio ? "studio" : "instant"}`}
							aria-label={studio ? "Show Studio crop" : "Show Instant framing"}
							aria-pressed={studio === edited}
							onClick={() => setEdited(studio)}
						>
							<svg aria-hidden="true" viewBox="0 0 628 370">
								<rect
									className="sheet"
									x={studio ? 48 : 42}
									y={studio ? 38 : 24}
									width={studio ? 532 : 544}
									height={studio ? 294 : 304}
									rx={studio ? 16 : 0}
								/>
								<g className={studio && edited ? "cropped" : ""}>
									<Flower x={353} y={205} size={290} />
									<text x={101} y={217} fill="currentColor" fontSize={100}>
										Bloom
									</text>
									{!studio && <Pointer x={294} y={210} scale={0.7} />}
								</g>
							</svg>
							{studio ? (
								edited && (
									<span className="caption">
										Move the type clear of the petals.
									</span>
								)
							) : (
								<span className="recorder" aria-hidden="true">
									<CircleStop /> 0:08 <Mic />
									<CirclePause />
									<RotateCcw />
									<Trash2 />
									<EllipsisVertical />
								</span>
							)}
						</button>
						<h3>{studio ? "Studio" : "Instant"} Mode</h3>
						<p>
							{studio
								? "Save the full-quality recording locally. Adjust zoom, padding and corners, then add captions."
								: "Cap uploads while you record. When you stop, the link is on your clipboard."}
						</p>
					</div>
				))}
			</div>
		</section>
	);
}

const tabs = ["Comments", "Summary", "Transcript"] as const;
const comments = [
	{ author: "Mia", message: "Could the B sit clear of the petals?" },
	{ author: "Jon", message: "Yes. I’ll move the type to the right." },
];
const transcript = [
	{ at: 0, line: "Here’s the Bloom layout." },
	{ at: 4, line: "Move the type clear of the petals." },
	{ at: 8, line: "On blue, the B overlaps. I’ll move it to the right." },
];

export function Share() {
	const player = usePlayer(8);
	const [annotated, setAnnotated] = useState(false);
	const [active, setActive] = useState(0);
	const id = useId();
	const viewer = useRef<HTMLDivElement>(null);
	const [fullscreen, setFullscreen] = useState(false);
	useEffect(() => setFullscreen(document.fullscreenEnabled), []);
	function jump(at: number) {
		player.seek(at);
		setAnnotated(at === 8);
	}
	return (
		<section className="wrap feedback" id={"share"}>
			<div className="row">
				<h2>Feedback at the exact second.</h2>
				<p>Open a comment to jump to the moment it refers to.</p>
			</div>
			<div className="share">
				<div className="viewer" ref={viewer}>
					<Artwork viewer player={player} annotated={annotated} />
					<div className="controls">
						<div className="progress">
							<span style={{ width: `${(player.time / duration) * 100}%` }} />
							<Scrubber player={player} />
						</div>
						<PlayButton player={player} />
						<span>{timecode(player.time)} / 0:12</span>
						<button
							className="speed"
							type="button"
							aria-label={`Playback speed ${player.speed}×`}
							onClick={() =>
								player.setSpeed(player.speed === 2 ? 0.5 : player.speed + 0.5)
							}
						>
							{player.speed}×
						</button>
						{fullscreen && (
							<button
								type="button"
								aria-label="Toggle fullscreen"
								onClick={async () => {
									try {
										if (document.fullscreenElement)
											await document.exitFullscreen();
										else await viewer.current?.requestFullscreen();
									} catch {
										setFullscreen(false);
									}
								}}
							>
								<Maximize size={20} />
							</button>
						)}
					</div>
				</div>
				<div className="discussion">
					<div className="tabs" role="tablist" aria-label="Example recording">
						{tabs.map((tab, i) => (
							<button
								key={tab}
								type="button"
								id={`${id}-${tab}`}
								role="tab"
								tabIndex={i === active ? 0 : -1}
								aria-selected={i === active}
								aria-controls={id}
								onClick={() => setActive(i)}
								onKeyDown={(event) => {
									const next = {
										ArrowRight: (i + 1) % 3,
										ArrowLeft: (i + 2) % 3,
										Home: 0,
										End: 2,
									}[event.key];
									if (next === undefined) return;
									event.preventDefault();
									setActive(next);
									document.getElementById(`${id}-${tabs[next]}`)?.focus();
								}}
							>
								{tab}
							</button>
						))}
					</div>
					<div
						className="panel"
						id={id}
						role="tabpanel"
						aria-labelledby={`${id}-${tabs[active]}`}
					>
						{tabs[active] === "Comments" ? (
							comments.map(({ author, message }) => (
								<button
									key={author}
									className="comment"
									type="button"
									onClick={() => jump(8)}
								>
									<span>{author[0]}</span>
									<span>
										<strong>
											{author}
											<span>0:08</span>
										</strong>
										{message}
									</span>
								</button>
							))
						) : tabs[active] === "Summary" ? (
							<p>
								The word and petals overlap. Jon separates them on white, then
								shifts the word right on blue to give the B more room.
							</p>
						) : (
							transcript.map(({ at, line }) => (
								<button
									key={at}
									className="line"
									type="button"
									onClick={() => jump(at)}
								>
									<strong>{timecode(at)}</strong>
									{line}
								</button>
							))
						)}
					</div>
					<h3>Read along or skim the summary.</h3>
					<p>
						Open the transcript for the full conversation, or use Cap’s AI
						summary to find the key points.
					</p>
				</div>
			</div>
		</section>
	);
}
