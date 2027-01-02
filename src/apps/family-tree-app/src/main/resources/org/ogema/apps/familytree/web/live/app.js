(function () {
	'use strict';

	var NODE_WIDTH = 210;
	var NODE_HEIGHT = 76;
	var H_GAP = 36;
	var V_GAP = 110;
	var FIT_PADDING = 60;
	var AVATAR_RADIUS = 20;
	var AVATAR_CX = -NODE_WIDTH / 2 + 34;
	var TEXT_X = -NODE_WIDTH / 2 + 64;

	var API = '../api';
	var treeId = null;
	var tree = {
		id: null,
		name: '',
		description: '',
		rootPerson: null,
		persons: [],
		parentChildRelations: [],
		partnerships: []
	};
	var selectedPersonId = null;
	var treeDeleted = false;
	var lastLayout = null;
	var fittedOnce = false;

	var ws = null;
	var wsPort = 8181;
	var wsPath = '/familytree';
	var reconnectDelay = 1000;
	var reconnectTimer = null;
	var OTP_SUFFIX = (typeof otp_uri_ext === 'string' && otp_uri_ext) ? otp_uri_ext : '';

	function treeApi(path) {
		if (!treeId) {
			throw new Error('Kein Stammbaum ausgewählt');
		}
		return API + '/trees/' + encodeURIComponent(treeId) + path;
	}

	function withOtp(url) {
		if (!OTP_SUFFIX) {
			return url;
		}
		return url + (url.indexOf('?') === -1 ? '?' : '&') + OTP_SUFFIX;
	}

	var svg = d3.select('#tree-svg');
	svg.append('defs').append('clipPath')
		.attr('id', 'node-avatar-clip')
		.append('circle')
		.attr('cx', AVATAR_CX)
		.attr('cy', 0)
		.attr('r', AVATAR_RADIUS);
	var viewport = svg.select('#viewport');
	var partnershipLayer = viewport.append('g').attr('class', 'layer partnerships');
	var edgeLayer = viewport.append('g').attr('class', 'layer edges');
	var nodeLayer = viewport.append('g').attr('class', 'layer nodes');

	var zoomBehavior = d3.zoom().scaleExtent([0.15, 4]).on('zoom', function (event) {
		viewport.attr('transform', event.transform);
	});
	svg.call(zoomBehavior);

	function byId(id) {
		return document.getElementById(id);
	}

	function displayName(person) {
		if (!person) {
			return 'Unbenannt';
		}
		if (person.name) {
			return person.name;
		}
		var parts = [];
		if (person.title) {
			parts.push(person.title);
		}
		if (person.firstName) {
			parts.push(person.firstName);
		}
		if (person.lastName) {
			parts.push(person.lastName);
		}
		return parts.length ? parts.join(' ') : 'Unbenannt';
	}

	function initials(person) {
		var value = '';
		if (person && person.firstName) {
			value += person.firstName.trim().charAt(0);
		}
		if (person && person.lastName) {
			value += person.lastName.trim().charAt(0);
		}
		if (!value) {
			var name = displayName(person);
			value = name && name !== 'Unbenannt' ? name.charAt(0) : '?';
		}
		return value.toUpperCase();
	}

	function imageUrlForPerson(person) {
		var fileName = person && person.imageFile ? String(person.imageFile).trim() : '';
		if (!fileName || fileName === '.' || fileName === '..'
				|| fileName.indexOf('/') !== -1 || fileName.indexOf('\\') !== -1) {
			return '';
		}
		return withOtp(treeApi('/images/' + encodeURIComponent(fileName)));
	}

	function truncate(text, maxLength) {
		var value = String(text || '');
		if (value.length <= maxLength) {
			return value;
		}
		return value.slice(0, maxLength - 1) + '…';
	}

	function escapeHtml(value) {
		return String(value == null ? '' : value).replace(/[&<>"']/g, function (character) {
			switch (character) {
				case '&': return '&amp;';
				case '<': return '&lt;';
				case '>': return '&gt;';
				case '"': return '&quot;';
				case "'": return '&#39;';
				default: return character;
			}
		});
	}

	function pad2(number) {
		return number < 10 ? '0' + number : String(number);
	}

	function formatDate(ms) {
		if (!ms) {
			return '';
		}
		var date = new Date(ms);
		return pad2(date.getUTCDate()) + '.' + pad2(date.getUTCMonth() + 1) + '.' + date.getUTCFullYear();
	}

	function formatYear(ms) {
		if (!ms) {
			return '';
		}
		return String(new Date(ms).getUTCFullYear());
	}

	function formatDates(person) {
		var parts = [];
		if (person.birthDate) {
			parts.push('* ' + formatYear(person.birthDate));
		}
		if (person.deathDate) {
			parts.push('† ' + formatYear(person.deathDate));
		}
		return parts.join(' – ');
	}

	function genderLabel(gender) {
		switch (gender) {
			case 1: return 'Männlich';
			case 2: return 'Weiblich';
			case 3: return 'Divers / anderes';
			default: return 'Unbekannt';
		}
	}

	function relationLabel(type) {
		switch (type) {
			case 1: return 'Leiblich';
			case 2: return 'Adoptiv';
			case 3: return 'Pflege / Stief';
			default: return 'Unbekannt / andere';
		}
	}

	function partnershipStatusLabel(status) {
		switch (status) {
			case 1: return 'Verheiratet';
			case 2: return 'Nichteheliche Partnerschaft';
			case 3: return 'Geschieden / getrennt';
			case 4: return 'Verwitwet';
			default: return 'Unbekannt';
		}
	}

	function partnershipShortLabel(status) {
		switch (status) {
			case 1: return 'Ehe';
			case 2: return 'Partnerschaft';
			case 3: return 'getrennt';
			case 4: return 'verwitwet';
			default: return '';
		}
	}

	function birthSortValue(person) {
		return person.birthDate && person.birthDate > 0 ? person.birthDate : Infinity;
	}

	function comparePerson(a, b) {
		var dateDiff = birthSortValue(a) - birthSortValue(b);
		if (dateDiff !== 0 && !isNaN(dateDiff)) {
			return dateDiff;
		}
		var nameDiff = displayName(a).localeCompare(displayName(b), 'de');
		if (nameDiff !== 0) {
			return nameDiff;
		}
		return String(a.id).localeCompare(String(b.id));
	}

	function compareGroup(a, b) {
		var minA = Math.min.apply(null, a.map(birthSortValue));
		var minB = Math.min.apply(null, b.map(birthSortValue));
		if (minA !== minB && !isNaN(minA - minB)) {
			return minA - minB;
		}
		var nameA = a.map(displayName).sort()[0] || '';
		var nameB = b.map(displayName).sort()[0] || '';
		return nameA.localeCompare(nameB, 'de');
	}

	function computeLayout(data) {
		var persons = data.persons || [];
		var personMap = new Map();
		persons.forEach(function (person) {
			personMap.set(person.id, person);
		});

		var relations = (data.parentChildRelations || []).filter(function (relation) {
			return relation && personMap.has(relation.parent) && personMap.has(relation.child)
				&& relation.parent !== relation.child;
		});
		var partnerships = (data.partnerships || []).filter(function (partnership) {
			return partnership && personMap.has(partnership.partner1) && personMap.has(partnership.partner2)
				&& partnership.partner1 !== partnership.partner2;
		});

		var levels = new Map();
		persons.forEach(function (person) {
			levels.set(person.id, 0);
		});

		// Push children below their parents. The iteration bound also keeps cyclic data finite.
		for (var i = 0; i < persons.length; i++) {
			var changed = false;
			relations.forEach(function (relation) {
				var parentLevel = levels.get(relation.parent) || 0;
				var childLevel = levels.get(relation.child) || 0;
				if (childLevel < parentLevel + 1) {
					levels.set(relation.child, parentLevel + 1);
					changed = true;
				}
			});
			if (!changed) {
				break;
			}
		}

		// Partners should appear on the same generation level.
		for (var j = 0; j < Math.min(persons.length, 10); j++) {
			var partnerLevelChanged = false;
			partnerships.forEach(function (partnership) {
				var level1 = levels.get(partnership.partner1) || 0;
				var level2 = levels.get(partnership.partner2) || 0;
				var level = Math.max(level1, level2);
				if (level1 !== level) {
					levels.set(partnership.partner1, level);
					partnerLevelChanged = true;
				}
				if (level2 !== level) {
					levels.set(partnership.partner2, level);
					partnerLevelChanged = true;
				}
			});
			if (!partnerLevelChanged) {
				break;
			}
		}

		var minLevel = 0;
		if (persons.length > 0) {
			minLevel = Infinity;
			levels.forEach(function (level) {
				if (level < minLevel) {
					minLevel = level;
				}
			});
		}

		var parents = new Map();
		persons.forEach(function (person) {
			parents.set(person.id, person.id);
		});
		function find(id) {
			var root = id;
			while (parents.get(root) !== root) {
				root = parents.get(root);
			}
			var current = id;
			while (parents.get(current) !== root) {
				var next = parents.get(current);
				parents.set(current, root);
				current = next;
			}
			return root;
		}
		function union(a, b) {
			var rootA = find(a);
			var rootB = find(b);
			if (rootA !== rootB) {
				parents.set(rootB, rootA);
			}
		}
		partnerships.forEach(function (partnership) {
			union(partnership.partner1, partnership.partner2);
		});

		var buckets = new Map();
		persons.forEach(function (person) {
			var level = levels.get(person.id) || 0;
			if (!buckets.has(level)) {
				buckets.set(level, []);
			}
			buckets.get(level).push(person);
		});

		var positions = new Map();
		var sortedLevels = Array.from(buckets.keys()).sort(function (a, b) {
			return a - b;
		});
		sortedLevels.forEach(function (level) {
			var list = buckets.get(level);
			var groups = new Map();
			list.forEach(function (person) {
				var root = find(person.id);
				if (!groups.has(root)) {
					groups.set(root, []);
				}
				groups.get(root).push(person);
			});
			var groupList = Array.from(groups.values());
			groupList.forEach(function (group) {
				group.sort(comparePerson);
			});
			groupList.sort(compareGroup);
			var sorted = [];
			groupList.forEach(function (group) {
				sorted = sorted.concat(group);
			});

			var count = sorted.length;
			var totalWidth = (count - 1) * (NODE_WIDTH + H_GAP);
			var levelIndex = level - minLevel;
			sorted.forEach(function (person, index) {
				positions.set(person.id, {
					x: index * (NODE_WIDTH + H_GAP) - totalWidth / 2,
					y: levelIndex * (NODE_HEIGHT + V_GAP),
					level: levelIndex
				});
			});
		});

		var bounds;
		if (persons.length === 0) {
			bounds = { minX: 0, maxX: 0, minY: 0, maxY: 0 };
		}
		else {
			var minX = Infinity;
			var maxX = -Infinity;
			var minY = Infinity;
			var maxY = -Infinity;
			positions.forEach(function (position) {
				minX = Math.min(minX, position.x - NODE_WIDTH / 2);
				maxX = Math.max(maxX, position.x + NODE_WIDTH / 2);
				minY = Math.min(minY, position.y - NODE_HEIGHT / 2);
				maxY = Math.max(maxY, position.y + NODE_HEIGHT / 2);
			});
			bounds = { minX: minX, maxX: maxX, minY: minY, maxY: maxY };
		}

		return {
			persons: persons,
			relations: relations,
			partnerships: partnerships,
			positions: positions,
			bounds: bounds
		};
	}

	function edgePath(relation, layout) {
		var parentPos = layout.positions.get(relation.parent);
		var childPos = layout.positions.get(relation.child);
		if (!parentPos || !childPos) {
			return '';
		}
		var x1 = parentPos.x;
		var y1 = parentPos.y + NODE_HEIGHT / 2;
		var x2 = childPos.x;
		var y2 = childPos.y - NODE_HEIGHT / 2;
		if (y2 < y1) {
			y1 = parentPos.y;
			y2 = childPos.y;
		}
		var midY = (y1 + y2) / 2;
		return 'M ' + x1 + ' ' + y1 + ' C ' + x1 + ' ' + midY + ', ' + x2 + ' ' + midY + ', ' + x2 + ' ' + y2;
	}

	function partnershipCoords(partnership, layout) {
		var pos1 = layout.positions.get(partnership.partner1);
		var pos2 = layout.positions.get(partnership.partner2);
		if (!pos1 || !pos2) {
			return null;
		}
		var sameLevel = Math.abs(pos1.y - pos2.y) < 1;
		var x1;
		var y1;
		var x2;
		var y2;
		if (sameLevel) {
			var left = pos1.x <= pos2.x ? pos1 : pos2;
			var right = pos1.x <= pos2.x ? pos2 : pos1;
			x1 = left.x + NODE_WIDTH / 2;
			x2 = right.x - NODE_WIDTH / 2;
			if (x2 < x1) {
				x1 = left.x;
				x2 = right.x;
			}
			y1 = left.y;
			y2 = right.y;
		}
		else {
			x1 = pos1.x;
			y1 = pos1.y;
			x2 = pos2.x;
			y2 = pos2.y;
		}
		return {
			x1: x1,
			y1: y1,
			x2: x2,
			y2: y2,
			midX: (x1 + x2) / 2,
			midY: (y1 + y2) / 2
		};
	}

	function personTooltip(person) {
		var lines = [displayName(person)];
		if (person.nickname) {
			lines.push('Spitzname: ' + person.nickname);
		}
		if (person.birthName) {
			lines.push('Geburtsname: ' + person.birthName);
		}
		lines.push('Geschlecht: ' + genderLabel(person.gender));
		if (person.birthDate || person.birthPlace) {
			lines.push('Geburt: ' + [formatDate(person.birthDate), person.birthPlace].filter(Boolean).join(' in '));
		}
		if (person.deathDate || person.deathPlace) {
			lines.push('Tod: ' + [formatDate(person.deathDate), person.deathPlace].filter(Boolean).join(' in '));
		}
		if (person.occupation) {
			lines.push('Beruf: ' + person.occupation);
		}
		if (person.notes) {
			lines.push('Notizen: ' + person.notes);
		}
		return lines.join('\n');
	}

	function relationTooltip(relation, layout) {
		var parent = null;
		var child = null;
		layout.persons.forEach(function (person) {
			if (person.id === relation.parent) {
				parent = person;
			}
			if (person.id === relation.child) {
				child = person;
			}
		});
		var lines = [
			(displayName(parent) || 'Unbekannt') + ' → ' + (displayName(child) || 'Unbekannt'),
			'Beziehung: ' + relationLabel(relation.relationType)
		];
		if (relation.startDate) {
			lines.push('Beginn: ' + formatDate(relation.startDate));
		}
		if (relation.notes) {
			lines.push('Notizen: ' + relation.notes);
		}
		return lines.join('\n');
	}

	function partnershipTooltip(partnership, layout) {
		var partner1 = null;
		var partner2 = null;
		layout.persons.forEach(function (person) {
			if (person.id === partnership.partner1) {
				partner1 = person;
			}
			if (person.id === partnership.partner2) {
				partner2 = person;
			}
		});
		var lines = [
			displayName(partner1) + ' & ' + displayName(partner2),
			'Status: ' + partnershipStatusLabel(partnership.status)
		];
		if (partnership.startDate) {
			lines.push('Beginn: ' + formatDate(partnership.startDate));
		}
		if (partnership.endDate) {
			lines.push('Ende: ' + formatDate(partnership.endDate));
		}
		if (partnership.place) {
			lines.push('Ort: ' + partnership.place);
		}
		if (partnership.notes) {
			lines.push('Notizen: ' + partnership.notes);
		}
		return lines.join('\n');
	}

	function renderPartnerships(layout, highlightId) {
		var selection = partnershipLayer.selectAll('g.partnership').data(layout.partnerships, function (d) {
			return d.id;
		});
		var enter = selection.enter().append('g').attr('class', 'partnership').style('opacity', 0);
		enter.append('line').attr('class', 'partnership-line');
		enter.append('rect').attr('class', 'partnership-badge').attr('rx', 6);
		enter.append('text').attr('class', 'partnership-label');
		enter.append('title');

		var merged = enter.merge(selection);
		merged.attr('class', function (d) {
			var cls = 'partnership status-' + (d.status || 0);
			if (highlightId && d.id === highlightId) {
				cls += ' new';
			}
			return cls;
		});
		merged.select('line').each(function (d) {
			var coords = partnershipCoords(d, layout);
			var line = d3.select(this);
			if (!coords) {
				line.attr('x1', 0).attr('y1', 0).attr('x2', 0).attr('y2', 0);
				return;
			}
			line.attr('x1', coords.x1).attr('y1', coords.y1).attr('x2', coords.x2).attr('y2', coords.y2);
		});
		merged.select('rect.partnership-badge').each(function (d) {
			var coords = partnershipCoords(d, layout);
			var label = partnershipShortLabel(d.status);
			var badge = d3.select(this);
			if (!coords || !label) {
				badge.style('display', 'none');
				return;
			}
			var width = label.length * 5.8 + 14;
			badge.style('display', null)
				.attr('x', coords.midX - width / 2)
				.attr('y', coords.midY - 22)
				.attr('width', width)
				.attr('height', 17);
		});
		merged.select('text.partnership-label').each(function (d) {
			var coords = partnershipCoords(d, layout);
			var label = partnershipShortLabel(d.status);
			var text = d3.select(this);
			if (!coords || !label) {
				text.text('');
				return;
			}
			text.text(label).attr('x', coords.midX).attr('y', coords.midY - 10);
		});
		merged.select('title').text(function (d) {
			return partnershipTooltip(d, layout);
		});
		merged.transition().duration(350).style('opacity', 1);
		selection.exit().transition().duration(200).style('opacity', 0).remove();
	}

	function renderEdges(layout, highlightId) {
		var selection = edgeLayer.selectAll('path.edge').data(layout.relations, function (d) {
			return d.id || (d.parent + '->' + d.child);
		});
		var enter = selection.enter().append('path')
			.attr('class', 'edge')
			.attr('d', function (d) {
				return edgePath(d, layout);
			})
			.style('opacity', 0);
		enter.append('title');

		var merged = enter.merge(selection);
		merged.attr('class', function (d) {
			var cls = 'edge relation-' + (d.relationType || 0);
			if (highlightId && d.id === highlightId) {
				cls += ' new';
			}
			return cls;
		}).attr('d', function (d) {
			return edgePath(d, layout);
		});
		merged.select('title').text(function (d) {
			return relationTooltip(d, layout);
		});
		merged.transition().duration(350).style('opacity', 1);
		selection.exit().transition().duration(200).style('opacity', 0).remove();
	}

	function renderNodes(layout, highlightId) {
		var selection = nodeLayer.selectAll('g.node').data(layout.persons, function (d) {
			return d.id;
		});
		var enter = selection.enter().append('g')
			.attr('class', 'node')
			.attr('transform', function (d) {
				var position = layout.positions.get(d.id);
				return 'translate(' + position.x + ',' + position.y + ')';
			})
			.style('opacity', 0);
		enter.append('rect')
			.attr('class', 'node-card')
			.attr('x', -NODE_WIDTH / 2)
			.attr('y', -NODE_HEIGHT / 2)
			.attr('width', NODE_WIDTH)
			.attr('height', NODE_HEIGHT)
			.attr('rx', 12);
		enter.append('rect')
			.attr('class', 'gender-bar')
			.attr('x', -NODE_WIDTH / 2 + 7)
			.attr('y', -NODE_HEIGHT / 2 + 10)
			.attr('width', 4)
			.attr('height', NODE_HEIGHT - 20)
			.attr('rx', 2);
		enter.append('circle')
			.attr('class', 'avatar-bg')
			.attr('cx', AVATAR_CX)
			.attr('cy', 0)
			.attr('r', AVATAR_RADIUS);
		enter.append('text')
			.attr('class', 'avatar-initials')
			.attr('x', AVATAR_CX)
			.attr('y', 4)
			.attr('text-anchor', 'middle');
		enter.append('image')
			.attr('class', 'avatar-image')
			.attr('x', AVATAR_CX - AVATAR_RADIUS)
			.attr('y', -AVATAR_RADIUS)
			.attr('width', AVATAR_RADIUS * 2)
			.attr('height', AVATAR_RADIUS * 2)
			.attr('clip-path', 'url(#node-avatar-clip)')
			.attr('preserveAspectRatio', 'xMidYMid slice');
		enter.append('text')
			.attr('class', 'node-name')
			.attr('x', TEXT_X)
			.attr('y', -6);
		enter.append('text')
			.attr('class', 'node-nickname')
			.attr('x', TEXT_X)
			.attr('y', 2);
		enter.append('text')
			.attr('class', 'node-dates')
			.attr('x', TEXT_X)
			.attr('y', 12);
		enter.append('text')
			.attr('class', 'root-star')
			.attr('x', NODE_WIDTH / 2 - 10)
			.attr('y', -NODE_HEIGHT / 2 + 18);
		enter.append('title');

		var merged = enter.merge(selection);
		merged.attr('class', function (d) {
			var cls = 'node';
			if (tree.rootPerson && d.id === tree.rootPerson) {
				cls += ' root';
			}
			if (d.id === selectedPersonId) {
				cls += ' selected';
			}
			if (highlightId && d.id === highlightId) {
				cls += ' new';
			}
			return cls;
		});
		merged.select('rect.gender-bar').attr('class', function (d) {
			return 'gender-bar gender-' + (d.gender || 0);
		});
		merged.select('text.avatar-initials').text(function (d) {
			return initials(d);
		});
		merged.select('image.avatar-image')
			.attr('href', function (d) {
				return imageUrlForPerson(d);
			})
			.style('display', function (d) {
				return imageUrlForPerson(d) ? null : 'none';
			})
			.on('error', function () {
				d3.select(this).style('display', 'none');
			});
		merged.select('text.node-name')
			.attr('y', function (d) {
				return d.nickname ? -14 : -6;
			})
			.text(function (d) {
				return truncate(displayName(d), 20);
			});
		merged.select('text.node-nickname')
			.attr('y', function (d) {
				return 2;
			})
			.style('display', function (d) {
				return d.nickname ? null : 'none';
			})
			.text(function (d) {
				return truncate('„' + (d.nickname || '') + '“', 26);
			});
		merged.select('text.node-dates')
			.attr('y', function (d) {
				return d.nickname ? 18 : 12;
			})
			.text(function (d) {
				return formatDates(d);
			});
		merged.select('text.root-star').text(function (d) {
			return tree.rootPerson && d.id === tree.rootPerson ? '★' : '';
		});
		merged.select('title').text(function (d) {
			return personTooltip(d);
		});
		merged.on('click', function (event, d) {
			event.stopPropagation();
			selectedPersonId = selectedPersonId === d.id ? null : d.id;
			nodeLayer.selectAll('g.node').classed('selected', function (other) {
				return other.id === selectedPersonId;
			});
			renderDetails();
		});
		merged.transition().duration(350)
			.attr('transform', function (d) {
				var position = layout.positions.get(d.id);
				return 'translate(' + position.x + ',' + position.y + ')';
			})
			.style('opacity', 1);
		selection.exit().transition().duration(200).style('opacity', 0).remove();
	}

	function renderDetails() {
		var box = byId('person-details');
		if (!selectedPersonId) {
			box.className = 'details-box empty';
			box.textContent = 'Klicke auf eine Person im Stammbaum, um Details zu sehen.';
			return;
		}
		var person = null;
		for (var i = 0; i < tree.persons.length; i++) {
			if (tree.persons[i].id === selectedPersonId) {
				person = tree.persons[i];
				break;
			}
		}
		if (!person) {
			selectedPersonId = null;
			renderDetails();
			return;
		}
		var html = '<h4>' + escapeHtml(displayName(person)) + '</h4>';
		var imageUrl = imageUrlForPerson(person);
		if (imageUrl) {
			html += '<img class="details-photo" alt="Bild von ' + escapeHtml(displayName(person))
				+ '" src="' + escapeHtml(imageUrl) + '">';
		}
		html += '<dl>';
		if (person.title) {
			html += detailRow('Titel', person.title);
		}
		if (person.nickname) {
			html += detailRow('Spitzname', person.nickname);
		}
		html += detailRow('Geschlecht', genderLabel(person.gender));
		if (person.birthDate || person.birthPlace) {
			html += detailRow('Geboren', [formatDate(person.birthDate), person.birthPlace].filter(Boolean).join(' in '));
		}
		if (person.deathDate || person.deathPlace) {
			html += detailRow('Gestorben', [formatDate(person.deathDate), person.deathPlace].filter(Boolean).join(' in '));
		}
		if (person.birthName) {
			html += detailRow('Geburtsname', person.birthName);
		}
		if (person.occupation) {
			html += detailRow('Beruf', person.occupation);
		}
		if (person.notes) {
			html += detailRow('Notizen', person.notes);
		}
		if (imageUrl) {
			html += '<dt>Bild</dt><dd><a href="' + escapeHtml(imageUrl)
				+ '" target="_blank" rel="noopener noreferrer">' + escapeHtml(person.imageFile) + '</a></dd>';
		}
		html += '</dl>';
		box.className = 'details-box';
		box.innerHTML = html;
		var photo = box.querySelector('img.details-photo');
		if (photo) {
			photo.addEventListener('error', function () {
				photo.style.display = 'none';
			});
		}
	}

	function detailRow(label, value) {
		return '<dt>' + escapeHtml(label) + '</dt><dd>' + escapeHtml(value) + '</dd>';
	}

	function updateCounts(layout) {
		byId('person-count').textContent = String(layout.persons.length);
		byId('relation-count').textContent = String(layout.relations.length);
		byId('partnership-count').textContent = String(layout.partnerships.length);
	}

	function updateEventInfo(payload) {
		var label = 'Stammbaum aktualisiert';
		var event = payload && payload.event ? payload.event : 'initial';
		switch (event) {
			case 'personAdded':
				label = 'Neue Person hinzugefügt';
				break;
			case 'parentChildRelationAdded':
				label = 'Neue Eltern-Kind-Beziehung hinzugefügt';
				break;
			case 'partnershipAdded':
				label = 'Neue Partnerschaft hinzugefügt';
				break;
			case 'personUpdated':
				label = 'Person bearbeitet';
				break;
			case 'treeUpdated':
				label = 'Stammbaum-Metadaten aktualisiert';
				break;
			case 'initial':
			case 'snapshot':
				label = 'Stammbaum geladen';
				break;
			default:
				label = 'Stammbaum aktualisiert';
				break;
		}
		byId('last-event').textContent = label;
		byId('last-event-time').textContent = new Date().toLocaleTimeString('de-DE');
	}

	function updateEmptyState(layout) {
		var emptyState = byId('empty-state');
		if (layout.persons.length === 0) {
			emptyState.classList.remove('hidden');
		}
		else {
			emptyState.classList.add('hidden');
		}
	}

	function updateTreeHeader() {
		var title = byId('tree-title');
		if (title) {
			title.textContent = tree.name ? '– ' + tree.name : '';
		}
		if (tree.name) {
			document.title = 'Familienstammbaum – ' + tree.name;
		}
	}

	function updateTree(data, payload) {
		tree = {
			id: data.id || treeId,
			name: data.name || '',
			description: data.description || '',
			rootPerson: data.rootPerson || null,
			persons: data.persons || [],
			parentChildRelations: data.parentChildRelations || [],
			partnerships: data.partnerships || []
		};
		updateTreeHeader();
		if (selectedPersonId && !tree.persons.some(function (person) {
			return person.id === selectedPersonId;
		})) {
			selectedPersonId = null;
		}
		lastLayout = computeLayout(tree);
		var highlightId = payload && payload.entityId ? payload.entityId : null;
		renderPartnerships(lastLayout, highlightId);
		renderEdges(lastLayout, highlightId);
		renderNodes(lastLayout, highlightId);
		updateCounts(lastLayout);
		updateEventInfo(payload);
		updateEmptyState(lastLayout);
		renderDetails();
		if (!fittedOnce && lastLayout.persons.length > 0) {
			fittedOnce = true;
			window.setTimeout(function () {
				fitView(lastLayout);
			}, 30);
		}
	}

	function fitView(layout) {
		if (!layout) {
			return;
		}
		var svgNode = svg.node();
		var width = svgNode.clientWidth || 800;
		var height = svgNode.clientHeight || 600;
		if (layout.persons.length === 0) {
			svg.transition().duration(350).call(zoomBehavior.transform, d3.zoomIdentity);
			return;
		}
		var bounds = layout.bounds;
		var contentWidth = Math.max(bounds.maxX - bounds.minX + 2 * FIT_PADDING, 1);
		var contentHeight = Math.max(bounds.maxY - bounds.minY + 2 * FIT_PADDING, 1);
		var scale = Math.min(1.1, 0.92 * Math.min(width / contentWidth, height / contentHeight));
		if (!isFinite(scale) || scale <= 0) {
			scale = 1;
		}
		var centerX = (bounds.minX + bounds.maxX) / 2;
		var centerY = (bounds.minY + bounds.maxY) / 2;
		var transform = d3.zoomIdentity
			.translate(width / 2 - scale * centerX, height / 2 - scale * centerY)
			.scale(scale);
		svg.transition().duration(450).call(zoomBehavior.transform, transform);
	}

	function updateConnection(state, text) {
		var element = byId('connection-status');
		element.className = 'conn ' + state;
		element.textContent = text;
	}

	function buildWsUrl() {
		var protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
		var host = window.location.hostname || 'localhost';
		if (host.indexOf(':') !== -1 && host.charAt(0) !== '[') {
			host = '[' + host + ']';
		}
		var url = protocol + '//' + host + ':' + wsPort + wsPath;
		if (treeId) {
			url += (wsPath.indexOf('?') === -1 ? '?' : '&') + 'treeId=' + encodeURIComponent(treeId);
		}
		return url;
	}

	function scheduleReconnect() {
		if (reconnectTimer) {
			return;
		}
		var delay = reconnectDelay;
		updateConnection('disconnected', 'Getrennt – neuer Versuch in ' + Math.round(delay / 1000) + ' s');
		reconnectTimer = window.setTimeout(function () {
			reconnectTimer = null;
			reconnectDelay = Math.min(reconnectDelay * 2, 15000);
			connectWebSocket();
		}, delay);
	}

	function connectWebSocket() {
		if (reconnectTimer) {
			window.clearTimeout(reconnectTimer);
			reconnectTimer = null;
		}
		updateConnection('connecting', 'Verbinde …');
		var socket;
		try {
			socket = new WebSocket(buildWsUrl());
		}
		catch (error) {
			scheduleReconnect();
			return;
		}
		ws = socket;
		socket.onopen = function () {
			if (ws !== socket) {
				return;
			}
			reconnectDelay = 1000;
			updateConnection('connected', 'Live verbunden');
			if (treeId) {
				try {
					socket.send(JSON.stringify({ type: 'subscribe', treeId: treeId }));
				}
				catch (error) {
					// ignore
				}
			}
		};
		socket.onmessage = function (event) {
			if (ws !== socket) {
				return;
			}
			var payload;
			try {
				payload = JSON.parse(event.data);
			}
			catch (error) {
				console.warn('Ungültige WebSocket-Nachricht', error);
				return;
			}
			if (!payload) {
				return;
			}
			if (payload.type === 'error') {
				updateConnection('disconnected', payload.error || 'WebSocket-Fehler');
				return;
			}
			if (payload.treeId && treeId && payload.treeId !== treeId) {
				return;
			}
			if (payload.event === 'treeDeleted') {
				treeDeleted = true;
				updateConnection('disconnected', 'Stammbaum wurde gelöscht');
				window.setTimeout(function () {
					window.location.href = '../index.html';
				}, 500);
				return;
			}
			if (payload.tree) {
				updateTree(payload.tree, payload);
			}
		};
		socket.onclose = function () {
			if (ws !== socket) {
				return;
			}
			ws = null;
			if (treeDeleted) {
				return;
			}
			updateConnection('disconnected', 'Getrennt');
			scheduleReconnect();
		};
		socket.onerror = function () {
			if (ws !== socket) {
				return;
			}
			try {
				socket.close();
			}
			catch (error) {
				// ignore
			}
		};
	}

	function fetchTreeAndRender() {
		return FamilyTreeUI.fetchJson(treeApi('/tree')).then(function (data) {
			updateTree(data, { event: 'initial' });
		});
	}

	function init() {
		updateConnection('connecting', 'Verbinde …');
		FamilyTreeUI.resolveTreeId(API).then(function (resolved) {
			treeId = resolved;
			FamilyTreeUI.updateTreeLinks(treeId);
			return FamilyTreeUI.setupTreeSelector('tree-selector', API, treeId, 'index.html');
		}).then(function () {
			return FamilyTreeUI.fetchJson(treeApi('/config')).catch(function (error) {
				console.warn('WebSocket-Konfiguration konnte nicht geladen werden, verwende Standardwerte', error);
				return null;
			});
		}).then(function (config) {
			if (config && config.websocketPort) {
				wsPort = config.websocketPort;
			}
			if (config && config.websocketPath) {
				wsPath = config.websocketPath;
			}
			return fetchTreeAndRender();
		}).then(function () {
			connectWebSocket();
		}).catch(function (error) {
			updateConnection('disconnected', 'Fehler: ' + error.message);
			byId('last-event').textContent = 'Stammbaum konnte nicht geladen werden';
		});
	}

	byId('fit-button').addEventListener('click', function () {
		fitView(lastLayout);
	});
	byId('refresh-button').addEventListener('click', function () {
		if (ws && ws.readyState === WebSocket.OPEN) {
			ws.send(JSON.stringify({ type: 'refresh', treeId: treeId }));
		}
		else {
			fetchTreeAndRender().catch(function (error) {
				console.warn('Aktualisierung fehlgeschlagen', error);
			});
		}
	});

	init();
})();
