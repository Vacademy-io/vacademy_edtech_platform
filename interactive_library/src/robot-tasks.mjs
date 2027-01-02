/** Every robot page: what it asks for, which field and robot it uses, and which blocks it offers. Used by tools/build_robots.mjs. */
const IN = 'Drive the robot into the green box and stop inside it.', ALL = 'Visit every box. Stop inside each one for 1 second.', COINS = 'Collect all the coins.';
const MOVE = ['Movement', 'Control'], LOOP = [...MOVE, 'Loops'], FUN = [...LOOP, 'Functions'], COND = [...LOOP, 'Conditions', 'Sensors', 'Logic', 'Functions'];
const C = (file, topic, title, goal, show, more = {}) => ({ id: file.toLowerCase(), file, topic, title, goal, show, robot: 'twBasic', world: 'challenges_basic', ...more });
const max = (n) => ` Use at most ${n} block${n > 1 ? 's' : ''}.`;
const FIRST = 'First moves', MAZE = 'Robot mazes', DUNGEON = 'Dungeon adventures', LOOPS = 'Loops', IFS = 'Decisions with colour', FUNCS = 'Functions and planning', SENSE = 'Sensors', FREE = 'Open practice fields';

export const CHALLENGES = [
  C('basic-1', FIRST, 'Move forward', IN, MOVE, { hint: 'Join a "Move Forward" block to "When started", then press Run.' }),
  C('basic-2', FIRST, 'Move forward three times', IN, MOVE, { hint: 'One "Move Forward" block moves the robot by one square.' }),
  C('basic-3', FIRST, 'Turn right', IN, MOVE, { hint: 'A turn does not move the robot to another square. Turn first, then move.' }),
  C('basic-4', FIRST, 'Around the corner', IN, MOVE, { hint: 'Count the squares up, then the squares across.' }),
  C('basic-5', FIRST, 'Behind you', IN, MOVE, { hint: 'You can reverse, or turn twice.' }),
  C('sleep-1', FIRST, 'Four stops', ALL, MOVE, { hint: 'The "sleep" block in Control makes the robot wait.' }),
  C('sleep-2', FIRST, 'Four stops, going back', ALL, MOVE, { hint: 'The boxes are behind the robot this time.' }),
  ...['Small maze: go round the wall', 'Small maze: another way round', 'Medium maze: three stops', 'Medium maze: tight corners', 'Big maze: find the way', 'Big maze: the long way'].map((t, i) =>
    C(`maze-${i + 1}`, MAZE, t, ALL, LOOP, { hint: 'Trace the way with your finger before you add blocks.' })),
  C('dungeon-0', DUNGEON, 'Enter the dungeon', `${IN} Do not fall off the path.`, MOVE),
  C('dungeon-1', DUNGEON, 'The winding path', `${IN} Do not fall off the path.`, MOVE),
  C('dungeon-2', DUNGEON, 'The broken floor', `${IN} The shortest way is not always the best.`, MOVE, { hint: 'One floor tile looks different. What happens if you drive over it?' }),
  C('dungeon-3', DUNGEON, 'Past the monster', `${IN} Watch out for the monster!`, LOOP, { hint: 'Watch how the monster moves before you start. Waiting can help.' }),
  C('dungeon-4', DUNGEON, 'Open the gate', `${IN} Something opens the gate.`, LOOP, { hint: 'Visit the yellow cylinder first and stay there for a moment.' }),
  C('dungeon-5', DUNGEON, 'Gate and trap', `${IN} Use everything you have learned.`, LOOP, { hint: 'Yellow cylinder first. Keep off the broken tile.' }),
  C('dungeon-6', DUNGEON, 'The ghost\'s rooms', `${IN} Watch out for the ghost and the broken tiles.`, LOOP),
  C('loops-0', LOOPS, 'Zigzag down', IN + max(4), LOOP, { hint: 'Find the moves that repeat and put them inside one repeat block.' }),
  C('loops-0b', LOOPS, 'Zigzag down, mirrored', IN + max(4), LOOP),
  C('loops-1', LOOPS, 'Stairs', IN + max(5), LOOP, { hint: 'Every stair is the same: forward, turn, forward, turn.' }),
  C('loops-2', LOOPS, 'Long stairs', IN + max(6), LOOP),
  C('loops-2b', LOOPS, 'Round the block', IN + max(4), LOOP),
  C('loops-2c', LOOPS, 'Stop on the way', ALL + max(9), LOOP),
  C('loops-2d', LOOPS, 'Two stops, one pattern', ALL + max(10), LOOP),
  C('loops-2e', LOOPS, 'A wall in between', ALL + max(10), LOOP),
  C('loops-3', LOOPS, 'A loop inside a loop', `${IN} You may need more than one repeat.${max(4)}`, LOOP),
  C('loops-3b', LOOPS, 'A loop inside a loop, mirrored', `${IN} You may need more than one repeat.${max(4)}`, LOOP),
  C('loops-4', LOOPS, 'Inside or outside the loop?', `${IN} Not every block has to be in a loop.${max(6)}`, LOOP),
  C('loops-4b', LOOPS, 'The long road', IN + max(7), LOOP),
  C('loops-5', LOOPS, 'Three coins', COINS + max(7), LOOP),
  C('loops-5b', LOOPS, 'Six coins', COINS + max(7), LOOP),
  C('loops-6', LOOPS, 'Coins on the stairs', COINS + max(10), LOOP),
  C('loops-7', LOOPS, 'The spiral', IN + max(8), [...LOOP, 'Variables', 'Math'], { hint: 'Each side is longer than the one before. A variable can keep the length.' }),
  ...[['1', 'Is the floor green?', 'forward or right'], ['2', 'Red or green?', 'left or right'], ['3', 'Drive, then decide', 'left or right'], ['4', 'Decide on the far side', 'left or right'], ['5', 'Two colours, four corners', 'four places'], ['6', 'Two colours, six places', 'six places'], ['7', 'Three colours', 'three places'], ['8', 'Three colours at the crossing', 'three places'], ['8b', 'Coloured or not?', 'four places'], ['9', 'Every colour has its own route', 'three places'], ['9b', 'Find the blue square', 'six places'], ['10', 'One colour leads to another', 'nine places'], ['11', 'One colour leads to another, shorter', 'nine places'], ['12', 'Three colours in a row', 'nine places']].map(([n, t, where]) =>
    C(`conditions-${n}`, IFS, t, `Drive into the green box. It can be in ${where}, and the place changes every time. The colour on the floor tells you where it is.`, COND, { hint: 'Reset a few times and write down which colour goes with which place. Then use the colour sensor with an "if" block.' })),
  C('abstraction-1', FUNCS, 'Ignore the alien', `${IN} Do not get distracted!`, FUN),
  C('abstraction-2', FUNCS, 'A zebra in the dungeon', IN, FUN),
  C('abstraction-3', FUNCS, 'The cat and the ball', IN + max(5), FUN, { hint: 'Some parts of the scene do not matter. Which ones do?' }),
  C('abstraction-4', FUNCS, 'Everything is spinning', COINS + max(4), FUN),
  C('abstraction-5', FUNCS, 'The flooded dungeon', `${IN} The green box changes place every time.`, COND),
  C('abstraction-6', FUNCS, 'One block only', IN + max(1), FUN, { hint: 'Make a function that holds all the moves. Blocks inside a function are not counted.' }),
  C('abstraction-7', FUNCS, 'Name your moves', IN + max(8), FUN, { hint: 'Give a group of moves a name with a function, then use the name.' }),
  C('abstraction-8', FUNCS, 'The long dungeon', IN + max(11), FUN),
  C('abstraction-9', FUNCS, 'Rooms that repeat', IN + max(12), FUN),
  C('abstraction-10', FUNCS, 'Coins among the stones', COINS + max(5), FUN),
  C('abstraction-11', FUNCS, 'Through the balloons', `${IN} The box changes place every time.`, COND),
];

// ---- our own fields: sizes in cm, the robot starts at the middle unless `start` says otherwise, y is ahead
const box = (position, size, color, more = {}) => ({ type: 'box', position, size, color, physicsOptions: 'false', receiveShadows: false, ...more });
const zone = (position, size = [25, 25, 25], color = '#00ff007c') => box(position, size, color);
const gate = ([x, y]) => zone([x, y, 12], [22, 22, 25], '#ff00005c');
const wall = (x, y, w, d, color = '#37474f', h = 12) => box([x, y, h / 2], [w, d, h], color, { physicsOptions: 'fixed', ultrasonicDetection: true });
const pick = (...v) => `randchoiceA(${v.map((x) => (Array.isArray(x) ? `[${x}]` : x)).join(',')})`;
const S = (id, title, goal, check, objects, more = {}) => ({ id, topic: SENSE, title, goal, check, world: 'challenges_basic', robot: more.robot ?? 'singleFollower', show: null, hint: more.hint, options: { imageURL: 'floors/plain.png', wall: true, imageScale: 2, startPosXYZ: more.start ?? null, startRot: more.rot ?? null, ...more.options, objects } });
export const SENSORS = [
  S('drive-distance', 'Drive exactly 75 cm', 'Drive the robot 75 cm forward and stop in the green box.', { one: 0 }, [zone([0, 75, 12], [12, 12, 25])], { hint: 'The wheels measure 5.6 cm across, so one full turn moves the robot about 17.6 cm. "Move steering for" can count turns or degrees.' }),
  S('drive-square', 'Drive a square', 'Drive a square with sides of 50 cm. Pass through all four boxes.', { multi: [0, 1, 2, 3] }, [zone([0, 50, 12], undefined, '#ff00007c'), zone([50, 50, 12], undefined, '#ff00007c'), zone([50, 0, 12], undefined, '#ff00007c'), zone([0, 0, 12], [14, 14, 25], '#ff00007c')], { hint: 'Four times the same: drive 50 cm, turn 90 degrees. Use a repeat block. The gyro tells you how far you have turned.' }),
  S('turn-gyro', 'Turn by angle', 'Turn 60 degrees to the right with the gyro, then drive into the green box.', { one: 0 }, [zone([65, 37.5, 12], [20, 20, 25]), box([32.5, 18.8, 0.05], [65, 1.5, 0.1], '#1565c0', { rotation: [0, 0, 30] })], { hint: 'Turn slowly until the gyro angle is 60. Then drive about 75 cm.' }),
  S('stop-before-wall', 'Stop before the wall', 'Drive towards the wall and stop close to it without touching. The wall moves every time.', { one: 0 }, [zone([0, pick(42, 57, 72), 12], [30, 16, 25]), wall(0, pick(62, 77, 92), 60, 3)], { hint: 'Keep driving while the ultrasonic distance is more than 10 cm.' }),
  S('stop-at-line', 'Stop at the red line', 'Drive until the colour sensor sees the red line, then stop. The line moves every time.', { one: 0 }, [zone([0, pick(31, 51, 71), 12], [25, 14, 25], '#00ff0030'), box([0, pick(40, 60, 80), 0.05], [60, 4, 0.1], '#ff0000')], { hint: 'Drive slowly. "wait until" the colour is red, then stop.' }),
  S('count-lines', 'Count the lines', 'Stop at the third black line. The gaps between the lines change every time.', { one: 0 }, [zone([0, pick(71, 61, 76), 12], [25, 14, 25], '#00ff0030'), box([0, pick(25, 20, 35), 0.05], [60, 4, 0.1], '#000000'), box([0, pick(40, 45, 60), 0.05], [60, 4, 0.1], '#000000'), box([0, pick(80, 70, 85), 0.05], [60, 4, 0.1], '#000000')], { hint: 'Wait for black, then wait until it is not black any more. That is one line.' }),
  S('red-left-green-right', 'Red: left. Green: right', 'Drive to the coloured square. Red means turn left, green means turn right. Then drive into the green box.', { one: 0 }, [zone([pick(-50, 50), 45, 12], [25, 45, 25]), box([0, 50, 0.05], [30, 30, 0.1], pick('#ff0000', '#00ff00'))], { hint: 'Read the colour once, then use "if … else".' }),
  S('turn-at-wall', 'Turn at the wall', 'Drive to the wall, turn right, and stop before the second wall. Both walls move every time.', { one: 0 }, [zone([pick(30, 50, 60), pick(40, 60, 70), 12], [24, 30, 25]), wall(0, pick(62, 82, 92), 160, 3), wall(pick(52, 72, 82), 30, 3, 120)], { hint: 'Drive until the distance is about 12 cm, turn 90 degrees, then do the same again.' }),
  S('open-side', 'Which way is open?', 'One side of the corridor is closed. Find the open side and drive into the green box.', { one: 0 }, [zone([pick(-60, 60), 50, 12]), wall(0, 72, 170, 3), wall(-15, 15, 3, 40), wall(15, 15, 3, 40), wall(pick(22, -22), 50, 3, 44)], { hint: 'Drive to the wall, turn to one side and measure the distance. If it is small, turn round.' }),
  S('wall-follow', 'Follow the wall', 'Drive along the wall on the left all the way to the green box. The ultrasonic sensor on the left side shows how far the wall is.', { one: 0 }, [zone([0, 85, 12]), wall(-20, -20, 3, 90), wall(-32, 43, 3, 42), wall(-26, 24, 15, 3), wall(-20, 82, 3, 40), wall(-26, 63, 15, 3)], { robot: 'maze', start: [0, -55, 0], hint: 'Too close: steer right. Too far: steer left. This robot has a sensor on its left side (port 3).' }),
  S('follow-curve', 'Follow the line: gentle curves', 'Follow the black line to the end. Pass through all the boxes.', { multi: [0, 1, 2, 3] }, [[-30, -23.4], [0, 4.8], [30, 18.2], [69, 59]].map(gate), { start: [-60, -75, 0], rot: 28, options: { imageURL: 'floors/curve.png', imageScale: 1 }, hint: 'The sensor sees black on the line and white beside it. On black steer one way, on white steer the other way, so the robot follows the edge.' }),
  S('follow-corners', 'Follow the line: sharp corners', 'Follow the black line round the sharp corners. Pass through all the boxes.', { multi: [0, 1, 2, 3] }, [[-70, 0], [5, -50], [30, 0], [60, 80]].map(gate), { start: [-70, -75, 0], options: { imageURL: 'floors/corners.png', imageScale: 1 }, hint: 'Slow down. At a sharp corner the robot has to turn almost on the spot.' }),
  S('follow-loop', 'Follow the line: round track', 'Drive one full lap along the black line. Pass through all the boxes.', { multi: [0, 1, 2, 3] }, [[0, 62], [-52, 6], [0, -62], [66, -20]].map(gate), { start: [72, 0, 0], rot: -30, options: { imageURL: 'floors/loop.png', imageScale: 1 }, hint: 'Use the amount of reflected light, not only black or white. The more it differs from the middle value, the more you steer. This is called proportional control.' }),
  S('push-box', 'Push the box home', 'Push the orange box into the green area, then stop.', { push: [1, 0] }, [box([0, 70, 0.05], [40, 34, 0.1], '#00c853'), box([0, 30, 5], [10, 10, 10], '#ff9800', { physicsOptions: { mass: 60, friction: 0.5, restitution: 0.1, dampLinear: 0.4, dampAngular: 0.4 } })], { hint: 'Drive slowly, so that the box does not slide away.' }),
  S('clear-circle', 'Clear the circle', 'Push all three cans out of the blue circle. The robot may leave it too.', { clear: [0, 1, 2], radius: 45 }, [0, 1, 2].map((i) => ({ type: 'cylinder', position: [[0, 28, 5], [26, -8, 5], [-26, -8, 5]][i], size: [8, 8, 10], color: ['#e53935', '#43a047', '#fdd835'][i], physicsOptions: { mass: 40, friction: 0.5, restitution: 0.1, dampLinear: 0.4, dampAngular: 0.4 } })), { options: { imageURL: 'floors/circle.png', imageScale: 2 }, hint: 'Turn until the ultrasonic sensor sees a can, then push it and come back.' }),
  S('find-box', 'Find the hidden post', 'A red post stands somewhere around the robot. Turn until the sensor sees it, then drive up to it and stop.', { one: 0 }, [zone([pick(52, 0, -52, 37), pick(30, 60, 30, -47), 12], [46, 46, 25], '#00ff0030'), { type: 'cylinder', position: [pick(52, 0, -52, 37), pick(30, 60, 30, -47), 10], size: [8, 8, 20], color: '#e53935', physicsOptions: 'fixed' }], { hint: 'Spin slowly until the distance drops below 70 cm. The walls are further away than that.' }),
];
const D = (id, title, goal, hint) => ({ id, topic: 'Draw with the robot', title, goal, hint, world: 'challenges_basic', robot: 'singleFollower', show: null, open: true, options: { imageURL: 'floors/paper.png', imageScale: 2, wall: false, objects: [] } });
export const DRAW = [
  D('draw-shapes', 'Draw shapes', 'Put the pen down and draw a triangle, a square and a hexagon.', 'For a shape with n sides, turn 360 ÷ n degrees at every corner.'),
  D('draw-star', 'Draw a star', 'Draw a star with five points.', 'Turn 144 degrees at every point, five times.'),
  D('draw-spiral', 'Draw a spiral', 'Draw a spiral that grows with every turn.', 'Keep the length of the side in a variable and make it bigger each time.'),
];
const F = (id, title, goal, world, options, robot = 'singleFollower', hint) => ({ id, topic: FREE, title, goal, hint, world, options, robot, show: null, open: true });
export const FIELDS = [
  F('field-grid', 'Empty field with a grid', 'A free field with 20 cm squares. Try out any idea.', 'grid', {}),
  F('field-maze', 'Maze, new every time', 'Find a way out of the maze with three distance sensors.', 'maze', { mazeType: 'perfect', columns: 6, rows: 6 }, 'maze', 'Keep one hand on the wall: always turn left if you can, else straight, else right.'),
  F('field-maze-loops', 'Maze with loops', 'In this maze one wall does not lead everywhere. Can your robot still find its way?', 'maze', { mazeType: 'imperfect', columns: 7, rows: 7 }, 'maze'),
  ...[['simple', 'Line track: curves'], ['sharp', 'Line track: sharp turns'], ['gaps1', 'Line track: gaps'], ['gaps2', 'Line track: gaps on curves'], ['obstacles1', 'Line track: obstacles'], ['obstacles2', 'Line track: blocked sides'], ['obstacles3', 'Line track: obstacles at the edge'], ['obstacles4', 'Line track: obstacles of any size'], ['junctions1', 'Line track: junctions'], ['junctions2', 'Line track: follow the green marks']].map(([image, t]) => F(`track-${image}`, t, 'Write a program that follows the line from start to end.', 'lineFollowing', { image }, image.startsWith('junc') ? 'doubleFollower' : 'singleFollower', 'Follow the edge of the line, not its middle.')),
  F('gyro-straight', 'Drive straight with the gyro', 'Keep the robot straight on the long road.', 'gyro', { image: 'straight' }, undefined, 'Steer by the gyro angle: if it is not 0, steer back.'),
  F('gyro-square', 'Square laps with the gyro', 'Drive square laps without drifting off the path.', 'gyro', { image: 'square' }),
  F('gyro-random', 'Start facing anywhere', 'The robot starts in a random direction. Turn it straight and drive off.', 'gyro', { image: 'randomDirection' }),
  ...[['fixedDummies', 'Sumo ring: still opponents'], ['randomDummies', 'Sumo ring: random opponents'], ['randomNoRed', 'Sumo ring without a border line'], ['fixedPillars', 'Sumo ring with pillars']].map(([image, t]) => F(`sumo-${image.toLowerCase()}`, t, 'Push the others out of the ring without leaving it yourself.', 'sumo', { image }, 'singleFollower', 'Turn until the ultrasonic sensor sees something, push, and back away when the colour sensor sees the edge.')),
  F('fire-shop', 'Rescue robot: fire in the shop', 'Seven people are inside the shop. Pick them up with the magnet and bring them to the rescue point of their colour. You have 8 minutes.', 'fireRescue', { challenge: 'grocers' }),
  F('fire-warehouse', 'Rescue robot: fire in the warehouse', 'Pick people up with the magnet and bring them to the rescue point of their colour. Watch for the ramp and the door that opens by itself. You have 10 minutes.', 'fireRescue', { challenge: 'warehouse' }),
  F('football', 'Robot football', 'Catch the ball, drive to the other side and kick it into the goal with the magnet.', 'football', {}, 'football'),
];
export const TASKS = [...CHALLENGES, ...SENSORS, ...DRAW, ...FIELDS];
