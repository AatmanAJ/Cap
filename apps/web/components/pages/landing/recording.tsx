import {
	Captions,
	Clapperboard,
	Link2,
	Maximize,
	Pause,
	Play,
	RotateCcw,
	Search,
	SkipBack,
	SkipForward,
	SlidersHorizontal,
} from "lucide-react";
import { useEffect, useId, useRef, useState } from "react";

import { Artwork, duration, Filmstrip, zooms } from "./bloom";

const timecode = (time: number) =>
	`0:${String(Math.floor(time)).padStart(2, "0")}`;
function usePlayer(initialTime: number, autoplay = false) {
	const surface = useRef<HTMLDivElement>(null);
	const [visible, setVisible] = useState(false);
	const [compact, setCompact] = useState(false);
	const started = useRef(false);
	const [time, setTime] = useState(initialTime);
	const [playing, setPlaying] = useState(false);
	const [speed, setSpeed] = useState(1);
	const [reduced, setReduced] = useState(false);
	useEffect(() => {
		const media = matchMedia("(prefers-reduced-motion: reduce)");
		const node = surface.current;
		if (!node) return;
		const update = () => {
			setReduced(media.matches);
			if (media.matches) {
				setPlaying(false);
				started.current = true;
			}
		};
		update();
		const size = new ResizeObserver(([entry]) => {
			if (entry) setCompact(entry.contentRect.width < 680);
		});
		const observer = new IntersectionObserver(([entry]) => {
			setVisible(Boolean(entry?.isIntersecting));
			if (autoplay && !started.current && entry?.isIntersecting) {
				started.current = true;
				setTime(0);
				setPlaying(true);
			}
		});
		observer.observe(node);
		size.observe(node);
		media.addEventListener("change", update);
		return () => {
			observer.disconnect();
			size.disconnect();
			media.removeEventListener("change", update);
		};
	}, [autoplay]);
	useEffect(() => {
		if (!playing || !visible) return;
		let last = performance.now();
		let frame = requestAnimationFrame(tick);
		function tick(now: number) {
			const elapsed = Math.max(0, now - last) / 1000;
			last = now;
			setTime((current) => Math.min(duration, current + elapsed * speed));
			frame = requestAnimationFrame(tick);
		}
		return () => cancelAnimationFrame(frame);
	}, [playing, speed, visible]);
	useEffect(() => {
		if (time === duration) setPlaying(false);
	}, [time]);

	function seek(seconds: number) {
		started.current = true;
		setPlaying(false);
		setTime(seconds);
	}
	function toggle() {
		started.current = true;
		if (time === duration) setTime(0);
		setPlaying(!playing);
	}
	return {
		time,
		playing,
		speed,
		setSpeed,
		reduced,
		seek,
		toggle,
		surface,
		compact,
	};
}

type Player = ReturnType<typeof usePlayer>;

function PlayButton({
	player,
	onPlay,
}: {
	player: Player;
	onPlay?: () => void;
}) {
	const Icon = player.playing
		? Pause
		: player.time === duration
			? RotateCcw
			: Play;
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
			<Icon
				size={16}
				fill={player.time === duration ? "none" : "currentColor"}
			/>
		</button>
	);
}

function Scrubber({ player }: { player: Player }) {
	const [hover, setHover] = useState<number>();
	return (
		<>
			{hover !== undefined && (
				<div
					aria-hidden="true"
					className="seek-tip"
					style={{ left: `${hover * 100}%` }}
				>
					{timecode(hover * duration)}
				</div>
			)}
			<input
				className="scrubber"
				type="range"
				aria-label="Recording position"
				min={0}
				max={duration}
				step={0.1}
				value={player.time}
				aria-valuetext={timecode(player.time)}
				onPointerMove={(event) => {
					if (event.pointerType !== "mouse") return;
					const { left, width } = event.currentTarget.getBoundingClientRect();
					setHover(Math.max(0, Math.min(1, (event.clientX - left) / width)));
				}}
				onPointerLeave={() => setHover(undefined)}
				onChange={(event) => player.seek(event.currentTarget.valueAsNumber)}
			/>
		</>
	);
}

export function Editor({ onPlay }: { onPlay: () => void }) {
	const player = usePlayer(4, true);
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
			<div className="preview" ref={player.surface}>
				<Artwork
					time={player.time}
					format={player.compact ? "phone" : "desktop"}
					reduced={player.reduced}
					crop={scale}
				/>
				{captions && (
					<span className="caption">
						{player.time < 6
							? "Move the type clear of the petals."
							: "Shift the B to the right."}
					</span>
				)}
			</div>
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
						aria-label="Captions"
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
						<Filmstrip />
						{split !== null && (
							<i style={{ left: `${(split / duration) * 100}%` }} />
						)}
					</div>
					<div className="zooms">
						{zooms.map(({ start, end, factor }) => (
							<span
								key={start}
								data-active={player.time >= start && player.time < end}
								style={{
									left: `${(100 * start) / duration}%`,
									width: `${(100 * (end - start)) / duration}%`,
								}}
							>
								<Search size={14} />
								<span>Automatic Zoom</span>
								{factor}×
							</span>
						))}
					</div>
					<div className="needle" style={{ left: position }} />
					<Scrubber player={player} />
				</div>
			</div>
		</section>
	);
}

export function Modes() {
	const [studio, setStudio] = useState(true);
	return (
		<section className="wrap modes" id={"modes"}>
			<h2>What happens when you stop?</h2>
			<div className="mode-choice">
				<div>
					<button
						type="button"
						id={"instant"}
						aria-pressed={!studio}
						onClick={() => setStudio(false)}
					>
						<Link2 />
						<span>
							<strong>Instant Mode</strong>Cap uploads while you record. When
							you stop, the link is on your clipboard.
						</span>
					</button>
					<button
						type="button"
						id={"studio"}
						aria-pressed={studio}
						onClick={() => setStudio(true)}
					>
						<SlidersHorizontal />
						<span>
							<strong>Studio Mode</strong>Save the full-quality recording
							locally. Adjust zoom, padding and corners, then add captions.
						</span>
					</button>
				</div>
				<div className="comparison" data-edited={studio}>
					<div>
						<Artwork time={4} format="modes" reduced />
						{studio && (
							<span className="caption">
								Move the type clear of the petals.
							</span>
						)}
					</div>
					<span className="mode-note">
						{studio ? "Studio · Edited" : "Instant · Original"}
					</span>
				</div>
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
	const [annotation, setAnnotation] = useState<string>();
	const [active, setActive] = useState(0);
	const id = useId();
	const viewer = player.surface;
	const [fullscreen, setFullscreen] = useState(false);
	useEffect(() => setFullscreen(document.fullscreenEnabled), []);
	function jump(at: number, author?: string) {
		player.seek(at);
		setAnnotation(author);
	}
	return (
		<section className="wrap feedback" id={"share"}>
			<div className="row">
				<h2>Feedback at the exact second.</h2>
				<p>Open a comment to jump to the moment it refers to.</p>
			</div>
			<div className="share">
				<div className="viewer" ref={viewer}>
					<Artwork
						time={player.time}
						format="viewer"
						reduced={player.reduced}
						annotated={!!annotation}
					/>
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
									aria-current={annotation === author && player.time === 8}
									onClick={() => jump(8, author)}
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
