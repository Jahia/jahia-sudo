import React from 'react';
import PropTypes from 'prop-types';
import SudoNavItem from './SudoNavItem';

/**
 * Keeps a failure of the entry inside the entry. Without it, an error while the entry renders
 * reaches the app shell, which stops the whole interface of Jahia. With it, the entry shows
 * nothing and the rest of the navigation bar works.
 */
class EntryBoundary extends React.Component {
    constructor(props) {
        super(props);
        this.state = {hasFailed: false};
    }

    static getDerivedStateFromError() {
        return {hasFailed: true};
    }

    render() {
        return this.state.hasFailed ? null : this.props.children;
    }
}

EntryBoundary.propTypes = {
    children: PropTypes.node
};

/** The entry of the navigation bar, behind its boundary. The props of the group go to the entry. */
const SafeSudoNavItem = props => (
    <EntryBoundary>
        <SudoNavItem {...props}/>
    </EntryBoundary>
);

export default SafeSudoNavItem;
