/**
 * Copyright 2011-2018 Fraunhofer-Gesellschaft zur Förderung der angewandten Wissenschaften e.V.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.ogema.model.familytree;

import org.ogema.core.model.simple.IntegerResource;
import org.ogema.core.model.simple.StringResource;
import org.ogema.core.model.simple.TimeResource;
import org.ogema.model.prototypes.Data;

/**
 * A person in a family tree.
 * <p>
 * The inherited {@link #name()} may be used as display name, for example a
 * combination of first name and last name.
 */
public interface Person extends Data {

	/**
	 * First name(s) of the person.
	 */
	StringResource firstName();

	/**
	 * Last name of the person.
	 */
	StringResource lastName();

	/**
	 * Academic or honorific title, for example "Dr." or "Prof.".
	 */
	StringResource title();

	/**
	 * Birth name, if different from {@link #lastName()}.
	 */
	StringResource birthName();

	/**
	 * Nickname or second name of the person.
	 */
	StringResource nickname();

	/**
	 * File name of an image showing the person. The file is stored in the
	 * family-tree image directory ({@code data/family-tree} by default).
	 */
	StringResource imageFile();

	/**
	 * Gender<br>
	 * 0: unknown / not specified<br>
	 * 1: male<br>
	 * 2: female<br>
	 * 3: diverse / other
	 */
	IntegerResource gender();

	/**
	 * Date of birth in ms since epoch. 0 means unknown.
	 */
	TimeResource birthDate();

	/**
	 * Date of death in ms since epoch. 0 means unknown or still alive.
	 */
	TimeResource deathDate();

	/**
	 * Place of birth.
	 */
	StringResource birthPlace();

	/**
	 * Place of death.
	 */
	StringResource deathPlace();

	/**
	 * Occupation or profession.
	 */
	StringResource occupation();

	/**
	 * Free-text notes about the person.
	 */
	StringResource notes();
}
